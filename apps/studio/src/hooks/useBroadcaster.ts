import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type {
  CreateSessionResponse,
  IceServer,
  ServerMessage,
  SessionSummary,
  SignalData,
  BroadcastState,
} from '../../../../shared/protocol.ts';
import { WS_PATH } from '../../../../shared/protocol.ts';
import { createSession, revokeSession, rotateSession, ApiRequestError } from '../lib/api.ts';
import type { AppSettings } from '../lib/settings.ts';

export type StreamPhase = 'idle' | 'starting' | 'live' | 'paused' | 'reconnecting' | 'error';
export type ConnectionQuality = 'excellent' | 'good' | 'fair' | 'poor';

export interface Diagnostics {
  bitrateKbps: number;
  fps: number;
  droppedFrames: number;
  rttMs: number;
  jitterMs: number;
  quality: ConnectionQuality;
  limitation: string;
  network: string;
  codec: string;
  audioBitrateKbps: number;
}

export interface UseBroadcasterResult {
  phase: StreamPhase;
  session: CreateSessionResponse | null;
  sessionPassword: string | null;
  error: string | null;
  viewers: number;
  elapsedSeconds: number;
  diagnostics: Diagnostics;
  start: () => Promise<void>;
  stop: () => Promise<void>;
  pause: () => Promise<void>;
  resume: () => Promise<void>;
  retry: () => void;
  rotateLink: () => Promise<void>;
  revokeAndStop: () => Promise<void>;
}

const INITIAL_DIAGNOSTICS: Diagnostics = {
  bitrateKbps: 0,
  fps: 0,
  droppedFrames: 0,
  rttMs: 0,
  jitterMs: 0,
  quality: 'good',
  limitation: 'none',
  network: 'unknown',
  codec: '—',
  audioBitrateKbps: 0,
};

function websocketUrl(sessionId: string): string {
  const url = new URL(WS_PATH, window.location.origin);
  url.protocol = url.protocol === 'https:' ? 'wss:' : 'ws:';
  url.searchParams.set('session', sessionId);
  url.searchParams.set('role', 'broadcaster');
  return url.toString();
}

function networkType(): string {
  const connection = (
    navigator as Navigator & {
      connection?: { effectiveType?: string; type?: string; downlink?: number };
    }
  ).connection;
  if (!connection) return 'unknown';
  if (connection.type && connection.type !== 'unknown') return connection.type;
  return connection.effectiveType ?? 'unknown';
}

function qualityFrom(rtt: number, limitation: string, dropped: number): ConnectionQuality {
  if (limitation === 'bandwidth' || rtt > 280) return 'poor';
  if (limitation === 'cpu' || rtt > 160 || dropped > 4) return 'fair';
  if (rtt < 70 && dropped === 0) return 'excellent';
  return 'good';
}

function userFacing(message: string): string {
  return message;
}

interface PeerRecord {
  viewerId: string;
  pc: RTCPeerConnection;
  createdAt: number;
  connectionState: RTCPeerConnectionState;
}

export function useBroadcaster(
  settings: AppSettings,
  stream: MediaStream | null,
  videoTrack: MediaStreamTrack | null,
  audioTrack: MediaStreamTrack | null,
): UseBroadcasterResult {
  const [phase, setPhaseState] = useState<StreamPhase>('idle');
  const [session, setSession] = useState<CreateSessionResponse | null>(null);
  const [sessionPassword, setSessionPassword] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [viewers, setViewers] = useState(0);
  const [elapsedSeconds, setElapsedSeconds] = useState(0);
  const [diagnostics, setDiagnostics] = useState<Diagnostics>(INITIAL_DIAGNOSTICS);

  const phaseRef = useRef<StreamPhase>('idle');
  const sessionRef = useRef<CreateSessionResponse | null>(null);
  const peersRef = useRef<Map<string, PeerRecord>>(new Map());
  const wsRef = useRef<WebSocket | null>(null);
  const reconnectTimer = useRef<number | null>(null);
  const statsTimer = useRef<number | null>(null);
  const elapsedTimer = useRef<number | null>(null);
  const reconnectAttempts = useRef(0);
  const manualStop = useRef(false);
  const startedAt = useRef<number | null>(null);
  const maxBitrateRef = useRef(settings.bitrateKbps);
  const settingsRef = useRef(settings);
  const videoTrackRef = useRef(videoTrack);
  const audioTrackRef = useRef(audioTrack);
  const streamRef = useRef(stream);
  const pausedRef = useRef(false);
  const cpuStrikes = useRef(0);
  const autoReduced = useRef(false);
  const previousStats = useRef<{ bytes: number; at: number; audioBytes: number }>({ bytes: 0, at: 0, audioBytes: 0 });

  settingsRef.current = settings;
  videoTrackRef.current = videoTrack;
  audioTrackRef.current = audioTrack;
  streamRef.current = stream;

  const setPhase = useCallback((next: StreamPhase) => {
    phaseRef.current = next;
    setPhaseState(next);
  }, []);

  const send = useCallback((message: Record<string, unknown>): boolean => {
    const socket = wsRef.current;
    if (!socket || socket.readyState !== WebSocket.OPEN) return false;
    socket.send(JSON.stringify(message));
    return true;
  }, []);

  const clearTimers = useCallback(() => {
    if (reconnectTimer.current !== null) window.clearTimeout(reconnectTimer.current);
    reconnectTimer.current = null;
    if (statsTimer.current !== null) window.clearInterval(statsTimer.current);
    statsTimer.current = null;
    if (elapsedTimer.current !== null) window.clearInterval(elapsedTimer.current);
    elapsedTimer.current = null;
  }, []);

  const closePeer = useCallback((viewerId: string) => {
    const peer = peersRef.current.get(viewerId);
    if (!peer) return;
    peer.pc.onicecandidate = null;
    peer.pc.ontrack = null;
    peer.pc.close();
    peersRef.current.delete(viewerId);
  }, []);

  const closeAllPeers = useCallback(() => {
    for (const viewerId of [...peersRef.current.keys()]) closePeer(viewerId);
    setViewers(0);
  }, [closePeer]);

  const applySenderParameters = useCallback(async (sender: RTCRtpSender) => {
    try {
      const params = sender.getParameters();
      if (!params.encodings || params.encodings.length === 0) params.encodings = [{}];
      for (const encoding of params.encodings) {
        encoding.maxBitrate = Math.max(250_000, maxBitrateRef.current * 1000);
      }
      params.degradationPreference = settingsRef.current.degradation;
      await sender.setParameters(params);
    } catch {
      // Safari can reject parameter changes on inactive senders.
    }
  }, []);

  const applyCodecPreference = useCallback((pc: RTCPeerConnection) => {
    const preference = settingsRef.current.codec;
    if (preference === 'auto') return;
    if (typeof RTCRtpSender.getCapabilities !== 'function') return;
    const capabilities = RTCRtpSender.getCapabilities('video');
    if (!capabilities?.codecs) return;
    const needle = preference.toLowerCase();
    const select = (codec: RTCRtpCapabilities['codecs'][number]) => codec.mimeType.toLowerCase().includes(needle);
    const preferred = capabilities.codecs.filter(select);
    if (preferred.length === 0) return;
    const rest = capabilities.codecs.filter((codec) => !select(codec));
    for (const transceiver of pc.getTransceivers()) {
      if (transceiver.receiver.track.kind !== 'video') continue;
      try {
        transceiver.setCodecPreferences([...preferred, ...rest]);
      } catch {
        // Unsupported codec ordering is non-fatal.
      }
    }
  }, []);

  const makeOffer = useCallback(
    async (viewerId: string) => {
      const peer = peersRef.current.get(viewerId);
      if (!peer) return;
      try {
        applyCodecPreference(peer.pc);
        const offer = await peer.pc.createOffer();
        await peer.pc.setLocalDescription(offer);
        send({
          type: 'signal',
          target: viewerId,
          data: { type: 'offer', sdp: { type: 'offer', sdp: offer.sdp ?? '' } },
        });
      } catch (failure) {
        setError(userFacing(failure instanceof Error ? failure.message : 'Unable to negotiate with the receiver.'));
      }
    },
    [applyCodecPreference, send],
  );

  const syncPeerTracks = useCallback(
    async (peer: PeerRecord) => {
      const video = videoTrackRef.current;
      const audio = audioTrackRef.current;
      const senders = peer.pc.getSenders();
      let added = false;

      const videoSender = senders.find((sender) => sender.track?.kind === 'video') ??
        senders.find((sender) => !sender.track && peer.pc.getTransceivers().some((t) => t.sender === sender && t.receiver.track.kind === 'video'));
      if (videoSender) {
        await videoSender.replaceTrack(pausedRef.current ? null : video).catch(() => undefined);
        await applySenderParameters(videoSender);
      } else if (video) {
        const sender = peer.pc.addTrack(video, streamRef.current ?? new MediaStream([video]));
        await applySenderParameters(sender);
        added = true;
      }

      const audioSender = senders.find((sender) => sender.track?.kind === 'audio') ??
        senders.find((sender) => !sender.track && peer.pc.getTransceivers().some((t) => t.sender === sender && t.receiver.track.kind === 'audio'));
      if (audioSender) {
        await audioSender.replaceTrack(audio).catch(() => undefined);
      } else if (audio) {
        peer.pc.addTrack(audio, streamRef.current ?? new MediaStream([audio]));
        added = true;
      }

      if (added) await makeOffer(peer.viewerId);
    },
    [applySenderParameters, makeOffer],
  );

  const createPeer = useCallback(
    (viewerId: string) => {
      const activeSession = sessionRef.current;
      if (!activeSession) return;
      closePeer(viewerId);
      const pc = new RTCPeerConnection({
        iceServers: activeSession.iceServers as RTCIceServer[],
        bundlePolicy: 'max-bundle',
        rtcpMuxPolicy: 'require',
      });
      const record: PeerRecord = { viewerId, pc, createdAt: Date.now(), connectionState: 'new' };
      peersRef.current.set(viewerId, record);

      pc.onicecandidate = (event) => {
        if (!event.candidate) return;
        const candidate = event.candidate.toJSON();
        send({
          type: 'signal',
          target: viewerId,
          data: {
            type: 'candidate',
            candidate: {
              candidate: candidate.candidate ?? '',
              sdpMid: candidate.sdpMid ?? null,
              sdpMLineIndex: candidate.sdpMLineIndex ?? null,
              usernameFragment: candidate.usernameFragment ?? null,
            },
          },
        });
      };

      pc.onconnectionstatechange = () => {
        record.connectionState = pc.connectionState;
        if (pc.connectionState === 'failed') {
          try {
            pc.restartIce();
          } catch {
            closePeer(viewerId);
          }
        }
        if (pc.connectionState === 'closed') peersRef.current.delete(viewerId);
      };

      const video = videoTrackRef.current;
      const audio = audioTrackRef.current;
      if (video) {
        const sender = pc.addTrack(video, streamRef.current ?? new MediaStream([video]));
        void applySenderParameters(sender);
      }
      if (audio) pc.addTrack(audio, streamRef.current ?? new MediaStream([audio]));
      void makeOffer(viewerId);
    },
    [applySenderParameters, closePeer, makeOffer, send],
  );

  const handleServerMessage = useCallback(
    (message: ServerMessage) => {
      switch (message.type) {
        case 'ready': {
          reconnectAttempts.current = 0;
          setPhase(pausedRef.current ? 'paused' : 'live');
          setError(null);
          setViewers(message.viewerCount);
          setSession((current) =>
            current
              ? {
                  ...current,
                  session: message.session,
                  iceServers: message.iceServers,
                  policy: message.policy,
                }
              : current,
          );
          break;
        }
        case 'viewer-joined':
          setViewers(message.viewerCount);
          createPeer(message.viewerId);
          break;
        case 'viewer-left':
          closePeer(message.viewerId);
          setViewers(message.viewerCount);
          break;
        case 'viewer-count':
          setViewers(message.count);
          break;
        case 'signal': {
          const peer = peersRef.current.get(message.from);
          if (!peer) break;
          const data = message.data;
          if (data.type === 'answer') {
            void peer.pc
              .setRemoteDescription({ type: 'answer', sdp: data.sdp.sdp })
              .catch(() => setError('The receiver rejected the WebRTC answer.'));
          } else if (data.type === 'candidate') {
            void peer.pc
              .addIceCandidate({
                candidate: data.candidate.candidate,
                sdpMid: data.candidate.sdpMid ?? undefined,
                sdpMLineIndex: data.candidate.sdpMLineIndex ?? undefined,
                usernameFragment: data.candidate.usernameFragment ?? undefined,
              })
              .catch(() => undefined);
          }
          break;
        }
        case 'broadcaster-left':
          setError(
            message.reason === 'replaced'
              ? 'Another broadcaster connected to this session.'
              : 'The signaling connection ended. Reconnecting…',
          );
          if (message.reason === 'replaced') {
            manualStop.current = true;
            setPhase('error');
          }
          break;
        case 'session-revoked':
          manualStop.current = true;
          closeAllPeers();
          setSession(null);
          sessionRef.current = null;
          setPhase('error');
          setError('This streaming session was ended. Start a new session to go live.');
          clearTimers();
          wsRef.current?.close();
          break;
        case 'auth-error':
          setPhase('error');
          setError(message.message);
          manualStop.current = true;
          wsRef.current?.close();
          break;
        case 'error':
          if (message.code !== 'target_not_found') setError(message.message);
          break;
        case 'pong':
        case 'broadcaster-ready':
        case 'state':
          break;
        default:
          break;
      }
    },
    [clearTimers, closeAllPeers, closePeer, createPeer, setPhase],
  );

  const connectSocket = useCallback(
    (activeSession: CreateSessionResponse) => {
      const existing = wsRef.current;
      if (existing) {
        existing.onclose = null;
        existing.close();
      }
      const socket = new WebSocket(websocketUrl(activeSession.session.id));
      wsRef.current = socket;
      setPhase(reconnectAttempts.current > 0 ? 'reconnecting' : 'starting');

      socket.onopen = () => {
        socket.send(
          JSON.stringify({
            type: 'auth',
            credential: activeSession.broadcasterKey,
            displayName: activeSession.session.displayName,
          }),
        );
      };

      socket.onmessage = (event) => {
        try {
          const message = JSON.parse(String(event.data)) as ServerMessage;
          handleServerMessage(message);
        } catch {
          // Ignore malformed frames from a proxy.
        }
      };

      socket.onerror = () => {
        // onclose carries the actionable error.
      };

      socket.onclose = (event) => {
        if (wsRef.current !== socket) return;
        wsRef.current = null;
        closeAllPeers();
        if (manualStop.current) return;
        if (event.code === 4001 || event.code === 4003) return;
        const active = Boolean(sessionRef.current);
        if (!active) return;
        if (!settingsRef.current.autoReconnect) {
          setPhase('error');
          setError('Signaling disconnected. Reconnect to continue streaming.');
          return;
        }
        const attempt = (reconnectAttempts.current += 1);
        if (attempt > 8) {
          setPhase('error');
          setError('Could not reconnect to the signaling server. Check your network and try again.');
          return;
        }
        setPhase('reconnecting');
        const delay = Math.min(10_000, 500 * 2 ** (attempt - 1));
        reconnectTimer.current = window.setTimeout(() => {
          const current = sessionRef.current;
          if (current && !manualStop.current) connectSocket(current);
        }, delay);
      };
    },
    [closeAllPeers, handleServerMessage, setPhase],
  );

  const start = useCallback(async () => {
    if (phaseRef.current === 'starting' || phaseRef.current === 'live' || phaseRef.current === 'paused') return;
    if (!streamRef.current || !videoTrackRef.current) {
      setError('Camera is not ready yet. Allow camera access and try again.');
      return;
    }
    if (typeof RTCPeerConnection === 'undefined') {
      setError('This browser does not support WebRTC. Use current Chrome, Edge, Firefox or Safari.');
      setPhase('error');
      return;
    }
    manualStop.current = false;
    pausedRef.current = false;
    autoReduced.current = false;
    maxBitrateRef.current = settingsRef.current.bitrateKbps;
    setError(null);
    setPhase('starting');
    try {
      const created = await createSession({
        displayName: 'CamLink Camera',
        visibility: settingsRef.current.visibility,
        password: settingsRef.current.visibility === 'private' ? settingsRef.current.password : undefined,
        maxViewers: settingsRef.current.maxViewers,
        expiresInMinutes: 480,
      });
      sessionRef.current = created;
      setSession(created);
      setSessionPassword(settingsRef.current.visibility === 'private' ? settingsRef.current.password : null);
      startedAt.current = Date.now();
      setElapsedSeconds(0);
      setViewers(0);
      connectSocket(created);
      previousStats.current = { bytes: 0, at: 0, audioBytes: 0 };
      statsTimer.current = window.setInterval(() => void collectStats(), 1000);
      elapsedTimer.current = window.setInterval(() => {
        if (startedAt.current) setElapsedSeconds(Math.floor((Date.now() - startedAt.current) / 1000));
      }, 1000);
    } catch (failure) {
      const message =
        failure instanceof ApiRequestError
          ? failure.message
          : failure instanceof Error
            ? failure.message
            : 'Unable to create the streaming session.';
      setError(message);
      setPhase('error');
    }
  }, [connectSocket, setPhase]);

  const stopInternal = useCallback(
    async (revoke: boolean) => {
      manualStop.current = true;
      clearTimers();
      const active = sessionRef.current;
      const socket = wsRef.current;
      if (socket) {
        socket.onclose = null;
        if (socket.readyState === WebSocket.OPEN) socket.send(JSON.stringify({ type: 'bye' }));
        socket.close();
        wsRef.current = null;
      }
      closeAllPeers();
      if (revoke && active) {
        try {
          await revokeSession(active.session.id, active.broadcasterKey);
        } catch {
          // Expiry will clean up if the network is gone.
        }
      }
      sessionRef.current = null;
      setSession(null);
      setSessionPassword(null);
      setPhase('idle');
      setElapsedSeconds(0);
      setDiagnostics(INITIAL_DIAGNOSTICS);
      startedAt.current = null;
      reconnectAttempts.current = 0;
      pausedRef.current = false;
    },
    [clearTimers, closeAllPeers, setPhase],
  );

  const stop = useCallback(async () => {
    await stopInternal(true);
  }, [stopInternal]);

  const revokeAndStop = stop;

  const pause = useCallback(async () => {
    if (phaseRef.current !== 'live') return;
    pausedRef.current = true;
    for (const peer of peersRef.current.values()) {
      for (const sender of peer.pc.getSenders()) {
        if (sender.track?.kind === 'video' || peer.pc.getTransceivers().some((t) => t.sender === sender && t.receiver.track.kind === 'video')) {
          await sender.replaceTrack(null).catch(() => undefined);
        }
      }
    }
    send({ type: 'state', state: { paused: true } satisfies BroadcastState });
    setPhase('paused');
  }, [send, setPhase]);

  const resume = useCallback(async () => {
    if (phaseRef.current !== 'paused') return;
    pausedRef.current = false;
    for (const peer of peersRef.current.values()) {
      for (const sender of peer.pc.getSenders()) {
        if (sender.track?.kind === 'video' || peer.pc.getTransceivers().some((t) => t.sender === sender && t.receiver.track.kind === 'video')) {
          await sender.replaceTrack(videoTrackRef.current).catch(() => undefined);
        }
      }
    }
    send({ type: 'state', state: { paused: false } satisfies BroadcastState });
    setPhase('live');
  }, [send, setPhase]);

  const retry = useCallback(() => {
    const active = sessionRef.current;
    if (!active) {
      void start();
      return;
    }
    manualStop.current = false;
    reconnectAttempts.current = 0;
    connectSocket(active);
  }, [connectSocket, start]);

  const rotateLink = useCallback(async () => {
    const active = sessionRef.current;
    if (!active) return;
    try {
      const rotated = await rotateSession(active.session.id, active.broadcasterKey);
      const next: CreateSessionResponse = {
        ...active,
        session: rotated.session,
        viewerToken: rotated.viewerToken,
        viewerUrl: rotated.viewerUrl,
      };
      sessionRef.current = next;
      setSession(next);
      setViewers(0);
      closeAllPeers();
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : 'Unable to rotate the viewer link.');
    }
  }, [closeAllPeers]);

  const collectStats = useCallback(async () => {
    if (peersRef.current.size === 0) {
      setDiagnostics((current) => ({
        ...current,
        bitrateKbps: 0,
        fps: 0,
        droppedFrames: 0,
        rttMs: 0,
        jitterMs: 0,
        limitation: 'none',
        network: networkType(),
      }));
      return;
    }
    let bytes = 0;
    let audioBytes = 0;
    let fps = 0;
    let dropped = 0;
    let rtt = 0;
    let jitter = 0;
    let limitation = 'none';
    let codec = '—';
    let transceiverCount = 0;

    await Promise.all(
      [...peersRef.current.values()].map(async (peer) => {
        try {
          const report = await peer.pc.getStats();
          report.forEach((entry) => {
            const value = entry as unknown as Record<string, unknown>;
            if (entry.type === 'outbound-rtp' && value.kind === 'video') {
              transceiverCount += 1;
              bytes += Number(value.bytesSent ?? 0);
              fps += Number(value.framesPerSecond ?? 0);
              dropped += Number(value.framesDropped ?? 0);
              if (typeof value.qualityLimitationReason === 'string' && value.qualityLimitationReason !== 'none') {
                limitation = value.qualityLimitationReason;
              }
              if (typeof value.codecId === 'string') {
                const codecReport = report.get(value.codecId);
                if (codecReport && typeof (codecReport as unknown as { mimeType?: string }).mimeType === 'string') {
                  codec = String((codecReport as unknown as { mimeType: string }).mimeType).replace('video/', '').toUpperCase();
                }
              }
            }
            if (entry.type === 'outbound-rtp' && value.kind === 'audio') {
              audioBytes += Number(value.bytesSent ?? 0);
            }
            if (entry.type === 'candidate-pair' && (value.state === 'succeeded' || value.nominated === true)) {
              const candidateRtt = Number(value.currentRoundTripTime ?? 0);
              if (candidateRtt > 0) rtt = Math.max(rtt, candidateRtt * 1000);
              jitter = Math.max(jitter, Number(value.jitter ?? 0) * 1000);
            }
          });
        } catch {
          // Peer may be closing.
        }
      }),
    );

    const now = performance.now();
    const previous = previousStats.current;
    let bitrate = 0;
    let audioBitrate = 0;
    if (previous.at > 0) {
      const seconds = (now - previous.at) / 1000;
      if (seconds > 0.2) {
        bitrate = Math.max(0, ((bytes - previous.bytes) * 8) / 1000 / seconds);
        audioBitrate = Math.max(0, ((audioBytes - previous.audioBytes) * 8) / 1000 / seconds);
      }
    }
    previousStats.current = { bytes, at: now, audioBytes };
    const averageFps = transceiverCount > 0 ? fps / transceiverCount : 0;
    const quality = qualityFrom(rtt, limitation, dropped);

    if (settingsRef.current.thermalGuard && limitation === 'cpu' && averageFps < settingsRef.current.fps * 0.7) {
      cpuStrikes.current += 1;
      if (cpuStrikes.current >= 4 && !autoReduced.current && maxBitrateRef.current > 1200) {
        maxBitrateRef.current = Math.max(1000, Math.round(maxBitrateRef.current * 0.8));
        autoReduced.current = true;
        for (const peer of peersRef.current.values()) {
          for (const sender of peer.pc.getSenders()) {
            if (sender.track?.kind === 'video') void applySenderParameters(sender);
          }
        }
      }
    } else {
      cpuStrikes.current = 0;
    }

    const next: Diagnostics = {
      bitrateKbps: Math.round(bitrate),
      fps: Math.round(averageFps * 10) / 10,
      droppedFrames: dropped,
      rttMs: Math.round(rtt),
      jitterMs: Math.round(jitter),
      quality,
      limitation,
      network: networkType(),
      codec,
      audioBitrateKbps: Math.round(audioBitrate),
    };
    setDiagnostics(next);

    if (Math.floor(elapsedSecondsRef.current) % 2 === 0) {
      send({
        type: 'state',
        state: {
          resolution: `${videoTrackRef.current?.getSettings().width ?? 0}×${videoTrackRef.current?.getSettings().height ?? 0}`,
          fps: next.fps,
          bitrateKbps: next.bitrateKbps,
          droppedFrames: next.droppedFrames,
          latencyMs: next.rttMs,
          audioEnabled: Boolean(audioTrackRef.current?.enabled),
          codec: next.codec,
          network: next.network,
          paused: pausedRef.current,
        } satisfies BroadcastState,
      });
    }
  }, [applySenderParameters, send]);

  const elapsedSecondsRef = useRef(0);
  elapsedSecondsRef.current = elapsedSeconds;

  useEffect(() => {
    for (const peer of peersRef.current.values()) void syncPeerTracks(peer);
  }, [stream, videoTrack, audioTrack, syncPeerTracks]);

  useEffect(() => {
    maxBitrateRef.current = autoReduced.current
      ? Math.round(settings.bitrateKbps * 0.8)
      : settings.bitrateKbps;
    for (const peer of peersRef.current.values()) {
      for (const sender of peer.pc.getSenders()) {
        if (sender.track?.kind === 'video') void applySenderParameters(sender);
      }
    }
  }, [settings.bitrateKbps, settings.degradation, applySenderParameters]);

  useEffect(() => {
    return () => {
      manualStop.current = true;
      clearTimers();
      const socket = wsRef.current;
      if (socket) {
        socket.onclose = null;
        socket.close();
      }
      for (const peer of peersRef.current.values()) peer.pc.close();
      peersRef.current.clear();
    };
  }, [clearTimers]);

  const quality = useMemo(() => diagnostics.quality, [diagnostics.quality]);

  return {
    phase,
    session,
    sessionPassword,
    error,
    viewers,
    elapsedSeconds,
    diagnostics: { ...diagnostics, quality },
    start,
    stop,
    pause,
    resume,
    retry,
    rotateLink,
    revokeAndStop,
  };
}
