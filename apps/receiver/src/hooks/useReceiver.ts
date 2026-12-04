import { useCallback, useEffect, useRef, useState } from 'react';
import type {
  BroadcastState,
  IceServer,
  JoinSessionResponse,
  ServerMessage,
  SessionSummary,
  SignalData,
} from '../../../../shared/protocol.ts';
import { WS_PATH } from '../../../../shared/protocol.ts';
import { ApiRequestError, joinSession } from '../lib/api.ts';

export type ReceiverStatus =
  | 'joining'
  | 'password'
  | 'waiting'
  | 'connecting'
  | 'live'
  | 'reconnecting'
  | 'error'
  | 'revoked';

export interface ReceiverStats {
  bitrateKbps: number;
  fps: number;
  width: number;
  height: number;
  packetsLost: number;
  jitterMs: number;
  rttMs: number;
  codec: string;
  quality: 'excellent' | 'good' | 'fair' | 'poor';
  audioBitrateKbps: number;
}

export interface UseReceiverResult {
  status: ReceiverStatus;
  session: SessionSummary | null;
  error: string | null;
  passwordRequired: boolean;
  stream: MediaStream | null;
  stats: ReceiverStats;
  broadcastState: BroadcastState | null;
  viewerCount: number;
  submitPassword: (password: string) => void;
  retry: () => void;
}

const INITIAL_STATS: ReceiverStats = {
  bitrateKbps: 0,
  fps: 0,
  width: 0,
  height: 0,
  packetsLost: 0,
  jitterMs: 0,
  rttMs: 0,
  codec: '—',
  quality: 'good',
  audioBitrateKbps: 0,
};

function wsUrl(sessionId: string): string {
  const url = new URL(WS_PATH, window.location.origin);
  url.protocol = url.protocol === 'https:' ? 'wss:' : 'ws:';
  url.searchParams.set('session', sessionId);
  url.searchParams.set('role', 'viewer');
  return url.toString();
}

function calcQuality(rtt: number, lost: number, limitation: string): ReceiverStats['quality'] {
  if (lost > 20 || rtt > 300 || limitation === 'bandwidth') return 'poor';
  if (lost > 4 || rtt > 170) return 'fair';
  if (rtt > 0 && rtt < 70 && lost === 0) return 'excellent';
  return 'good';
}

export function useReceiver({
  sessionId,
  token,
  initialPassword,
}: {
  sessionId: string;
  token: string;
  initialPassword: string;
}): UseReceiverResult {
  const [status, setStatusState] = useState<ReceiverStatus>('joining');
  const [session, setSession] = useState<SessionSummary | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [passwordRequired, setPasswordRequired] = useState(false);
  const [stream, setStream] = useState<MediaStream | null>(null);
  const [stats, setStats] = useState<ReceiverStats>(INITIAL_STATS);
  const [broadcastState, setBroadcastState] = useState<BroadcastState | null>(null);
  const [viewerCount, setViewerCount] = useState(0);

  const statusRef = useRef<ReceiverStatus>('joining');
  const wsRef = useRef<WebSocket | null>(null);
  const pcRef = useRef<RTCPeerConnection | null>(null);
  const remoteStreamRef = useRef<MediaStream | null>(null);
  const iceServersRef = useRef<IceServer[]>([]);
  const pendingCandidates = useRef<RTCIceCandidateInit[]>([]);
  const broadcasterPeerId = useRef<string | null>(null);
  const passwordRef = useRef(initialPassword);
  const manualRef = useRef(false);
  const reconnectAttempts = useRef(0);
  const reconnectTimer = useRef<number | null>(null);
  const statsTimer = useRef<number | null>(null);
  const previousStats = useRef<{ at: number; videoBytes: number; audioBytes: number }>({ at: 0, videoBytes: 0, audioBytes: 0 });
  const startRef = useRef<(() => void) | null>(null);

  const setStatus = useCallback((next: ReceiverStatus) => {
    statusRef.current = next;
    setStatusState(next);
  }, []);

  const closePeer = useCallback(() => {
    if (pcRef.current) {
      pcRef.current.onicecandidate = null;
      pcRef.current.ontrack = null;
      pcRef.current.close();
      pcRef.current = null;
    }
    pendingCandidates.current = [];
    broadcasterPeerId.current = null;
    if (statsTimer.current !== null) window.clearInterval(statsTimer.current);
    statsTimer.current = null;
    previousStats.current = { at: 0, videoBytes: 0, audioBytes: 0 };
    setStats(INITIAL_STATS);
  }, []);

  const send = useCallback((message: Record<string, unknown>) => {
    const socket = wsRef.current;
    if (socket && socket.readyState === WebSocket.OPEN) socket.send(JSON.stringify(message));
  }, []);

  const scheduleReconnect = useCallback(() => {
    if (manualRef.current) return;
    const attempt = (reconnectAttempts.current += 1);
    if (attempt > 10) {
      setStatus('error');
      setError('Could not reconnect to the broadcast. Make sure the phone is still streaming, then retry.');
      return;
    }
    setStatus('reconnecting');
    const delay = Math.min(10_000, 500 * 2 ** (attempt - 1));
    if (reconnectTimer.current !== null) window.clearTimeout(reconnectTimer.current);
    reconnectTimer.current = window.setTimeout(() => {
      reconnectTimer.current = null;
      startRef.current?.();
    }, delay);
  }, [setStatus]);

  const handleOffer = useCallback(
    async (from: string, sdp: string) => {
      closePeer();
      broadcasterPeerId.current = from;
      const pc = new RTCPeerConnection({
        iceServers: iceServersRef.current as RTCIceServer[],
        bundlePolicy: 'max-bundle',
        rtcpMuxPolicy: 'require',
      });
      pcRef.current = pc;
      setStatus('connecting');

      pc.onicecandidate = (event) => {
        if (!event.candidate) return;
        const candidate = event.candidate.toJSON();
        send({
          type: 'signal',
          target: from,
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

      pc.ontrack = (event) => {
        const remote = event.streams[0] ?? new MediaStream([event.track]);
        remoteStreamRef.current = remote;
        setStream(remote);
        setStatus('live');
      };

      pc.onconnectionstatechange = () => {
        if (!pcRef.current) return;
        if (pc.connectionState === 'connected') {
          setStatus('live');
          reconnectAttempts.current = 0;
        } else if (pc.connectionState === 'failed') {
          setStatus('reconnecting');
          try {
            pc.restartIce();
          } catch {
            closePeer();
            scheduleReconnect();
          }
        } else if (pc.connectionState === 'disconnected') {
          setStatus('reconnecting');
        }
      };

      try {
        await pc.setRemoteDescription({ type: 'offer', sdp });
        const queued = pendingCandidates.current;
        pendingCandidates.current = [];
        for (const candidate of queued) {
          await pc.addIceCandidate(candidate).catch(() => undefined);
        }
        const answer = await pc.createAnswer();
        await pc.setLocalDescription(answer);
        send({
          type: 'signal',
          target: from,
          data: { type: 'answer', sdp: { type: 'answer', sdp: answer.sdp ?? '' } },
        });
        if (!statsTimer.current) {
          statsTimer.current = window.setInterval(() => void collectStats(), 1000);
        }
      } catch {
        setStatus('reconnecting');
        scheduleReconnect();
      }
    },
    [closePeer, scheduleReconnect, send, setStatus],
  );

  const handleServerMessage = useCallback(
    (message: ServerMessage) => {
      switch (message.type) {
        case 'ready':
          setSession(message.session);
          setViewerCount(message.viewerCount);
          iceServersRef.current = message.iceServers;
          reconnectAttempts.current = 0;
          if (statusRef.current !== 'live') setStatus('waiting');
          setError(null);
          break;
        case 'broadcaster-ready':
          setViewerCount(message.viewerCount);
          if (statusRef.current !== 'live') setStatus('waiting');
          break;
        case 'broadcaster-left':
          closePeer();
          setStatus('waiting');
          setError('The camera disconnected. Waiting for it to come back…');
          break;
        case 'viewer-count':
          setViewerCount(message.count);
          break;
        case 'signal': {
          const data = message.data;
          if (data.type === 'offer') {
            void handleOffer(message.from, data.sdp.sdp);
          } else if (data.type === 'candidate') {
            const candidate: RTCIceCandidateInit = {
              candidate: data.candidate.candidate,
              sdpMid: data.candidate.sdpMid ?? undefined,
              sdpMLineIndex: data.candidate.sdpMLineIndex ?? undefined,
              usernameFragment: data.candidate.usernameFragment ?? undefined,
            };
            const pc = pcRef.current;
            if (pc?.remoteDescription) {
              void pc.addIceCandidate(candidate).catch(() => undefined);
            } else {
              pendingCandidates.current.push(candidate);
            }
          }
          break;
        }
        case 'state':
          setBroadcastState(message.state);
          break;
        case 'session-revoked':
          manualRef.current = true;
          closePeer();
          setStatus('revoked');
          setError('The broadcaster ended this session.');
          wsRef.current?.close();
          break;
        case 'auth-error':
          manualRef.current = true;
          setStatus('error');
          setError(message.message);
          wsRef.current?.close();
          break;
        case 'error':
          setError(message.message);
          break;
        case 'pong':
          break;
        default:
          break;
      }
    },
    [closePeer, handleOffer, setStatus],
  );

  const openSocket = useCallback(
    (grant: string) => {
      const existing = wsRef.current;
      if (existing) {
        existing.onclose = null;
        existing.close();
      }
      const socket = new WebSocket(wsUrl(sessionId));
      wsRef.current = socket;

      socket.onopen = () => {
        socket.send(JSON.stringify({ type: 'auth', credential: grant, displayName: 'Browser receiver' }));
      };
      socket.onmessage = (event) => {
        try {
          handleServerMessage(JSON.parse(String(event.data)) as ServerMessage);
        } catch {
          // Ignore malformed data.
        }
      };
      socket.onerror = () => {
        // onclose handles recovery.
      };
      socket.onclose = () => {
        if (wsRef.current !== socket) return;
        wsRef.current = null;
        if (manualRef.current) return;
        scheduleReconnect();
      };
    },
    [handleServerMessage, scheduleReconnect, sessionId],
  );

  const start = useCallback(async () => {
    if (!sessionId || !token) {
      setStatus('error');
      setError('This receiver link is missing its session or token.');
      return;
    }
    if (typeof RTCPeerConnection === 'undefined') {
      setStatus('error');
      setError('This browser does not support WebRTC playback. Use a current OBS/CEF or browser.');
      return;
    }
    if (reconnectTimer.current !== null) {
      window.clearTimeout(reconnectTimer.current);
      reconnectTimer.current = null;
    }
    setStatus('joining');
    setError(null);
    try {
      const joined: JoinSessionResponse = await joinSession(sessionId, {
        token,
        password: passwordRef.current || undefined,
        displayName: 'Browser receiver',
      });
      setSession(joined.session);
      iceServersRef.current = joined.iceServers;
      setPasswordRequired(false);
      openSocket(joined.grant);
    } catch (failure) {
      if (failure instanceof ApiRequestError) {
        if (failure.code === 'password_required' || failure.code === 'invalid_password') {
          setPasswordRequired(true);
          setStatus('password');
          setError(failure.code === 'invalid_password' ? 'That password is incorrect.' : null);
          return;
        }
        if (
          failure.code === 'session_not_found' ||
          failure.code === 'session_expired' ||
          failure.code === 'invalid_token' ||
          failure.code === 'session_full'
        ) {
          setStatus('error');
          setError(failure.message);
          return;
        }
      }
      if (reconnectAttempts.current < 3) {
        reconnectAttempts.current += 1;
        setStatus('reconnecting');
        setError('Cannot reach the broadcast server. Retrying…');
        reconnectTimer.current = window.setTimeout(() => {
          reconnectTimer.current = null;
          startRef.current?.();
        }, 1200 * reconnectAttempts.current);
      } else {
        setStatus('error');
        setError(failure instanceof Error ? failure.message : 'Unable to join this broadcast.');
      }
    }
  }, [openSocket, sessionId, setStatus, token]);

  startRef.current = () => void start();

  const collectStats = useCallback(async () => {
    const pc = pcRef.current;
    if (!pc) return;
    try {
      const report = await pc.getStats();
      let videoBytes = 0;
      let audioBytes = 0;
      let fps = 0;
      let width = 0;
      let height = 0;
      let packetsLost = 0;
      let jitter = 0;
      let rtt = 0;
      let codec = '—';
      let limitation = '';
      report.forEach((entry) => {
        const value = entry as unknown as Record<string, unknown>;
        if (entry.type === 'inbound-rtp' && value.kind === 'video') {
          videoBytes = Number(value.bytesReceived ?? 0);
          fps = Number(value.framesPerSecond ?? 0);
          width = Number(value.frameWidth ?? 0);
          height = Number(value.frameHeight ?? 0);
          packetsLost = Number(value.packetsLost ?? 0);
          jitter = Number(value.jitter ?? 0) * 1000;
          if (typeof value.codecId === 'string') {
            const codecReport = report.get(value.codecId) as unknown as { mimeType?: string } | undefined;
            if (codecReport?.mimeType) codec = codecReport.mimeType.replace('video/', '').toUpperCase();
          }
        }
        if (entry.type === 'inbound-rtp' && value.kind === 'audio') {
          audioBytes = Number(value.bytesReceived ?? 0);
        }
        if (entry.type === 'candidate-pair' && (value.state === 'succeeded' || value.nominated === true)) {
          rtt = Math.max(rtt, Number(value.currentRoundTripTime ?? 0) * 1000);
          jitter = Math.max(jitter, Number(value.jitter ?? 0) * 1000);
        }
        if (entry.type === 'transport' && typeof value.qualityLimitationReason === 'string') {
          limitation = value.qualityLimitationReason;
        }
      });

      const now = performance.now();
      const previous = previousStats.current;
      let bitrate = 0;
      let audioBitrate = 0;
      if (previous.at > 0) {
        const seconds = (now - previous.at) / 1000;
        if (seconds > 0.2) {
          bitrate = Math.max(0, ((videoBytes - previous.videoBytes) * 8) / 1000 / seconds);
          audioBitrate = Math.max(0, ((audioBytes - previous.audioBytes) * 8) / 1000 / seconds);
        }
      }
      previousStats.current = { at: now, videoBytes, audioBytes };
      setStats({
        bitrateKbps: Math.round(bitrate),
        fps: Math.round(fps * 10) / 10,
        width,
        height,
        packetsLost,
        jitterMs: Math.round(jitter),
        rttMs: Math.round(rtt),
        codec,
        quality: calcQuality(rtt, packetsLost, limitation),
        audioBitrateKbps: Math.round(audioBitrate),
      });
    } catch {
      // Ignore stats failures while the peer closes.
    }
  }, []);

  useEffect(() => {
    manualRef.current = false;
    void start();
    return () => {
      manualRef.current = true;
      if (reconnectTimer.current !== null) window.clearTimeout(reconnectTimer.current);
      if (statsTimer.current !== null) window.clearInterval(statsTimer.current);
      const socket = wsRef.current;
      if (socket) {
        socket.onclose = null;
        socket.close();
      }
      closePeer();
    };
    // The receiver joins once per page load.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const submitPassword = useCallback(
    (password: string) => {
      passwordRef.current = password;
      reconnectAttempts.current = 0;
      void start();
    },
    [start],
  );

  const retry = useCallback(() => {
    manualRef.current = false;
    reconnectAttempts.current = 0;
    void start();
  }, [start]);

  return {
    status,
    session,
    error,
    passwordRequired,
    stream,
    stats,
    broadcastState,
    viewerCount,
    submitPassword,
    retry,
  };
}
