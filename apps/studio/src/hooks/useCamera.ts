import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { RESOLUTION_PRESETS } from '../../../../shared/protocol.ts';
import type { AppSettings } from '../lib/settings.ts';
import { clamp } from '../lib/format.ts';

type CameraStatus = 'idle' | 'requesting' | 'ready' | 'error';

export interface CameraCapabilities extends MediaTrackCapabilities {
  torch?: boolean;
  zoom?: { min: number; max: number; step?: number };
  focusMode?: string[];
  exposureMode?: string[];
  exposureCompensation?: { min: number; max: number; step?: number };
  whiteBalanceMode?: string[];
}

export interface CameraSnapshot {
  width: number;
  height: number;
  frameRate: number;
  deviceId: string;
  facingMode: string;
}

export interface UseCameraResult {
  stream: MediaStream | null;
  videoTrack: MediaStreamTrack | null;
  audioTrack: MediaStreamTrack | null;
  devices: MediaDeviceInfo[];
  audioDevices: MediaDeviceInfo[];
  capabilities: CameraCapabilities;
  snapshot: CameraSnapshot | null;
  status: CameraStatus;
  error: string | null;
  warning: string | null;
  torchSupported: boolean;
  torchOn: boolean;
  zoomSupported: boolean;
  zoom: number;
  zoomRange: { min: number; max: number; step: number };
  focusSupported: boolean;
  focusMode: string;
  exposureSupported: boolean;
  exposureCompensation: number;
  exposureMode: string;
  whiteBalanceMode: string;
  wbSupported: boolean;
  audioLevel: number;
  start: () => Promise<void>;
  stop: () => void;
  switchCamera: () => void;
  selectDevice: (deviceId: string) => void;
  selectAudioDevice: (deviceId: string) => void;
  setTorch: (on: boolean) => Promise<void>;
  setZoom: (value: number) => Promise<void>;
  setFocus: (mode: string) => Promise<void>;
  focusAt: (x: number, y: number) => Promise<boolean>;
  setExposureCompensation: (value: number) => Promise<void>;
  setExposureMode: (mode: string) => Promise<void>;
  setWhiteBalanceMode: (mode: string) => Promise<void>;
  clearWarning: () => void;
}

function resolutionFor(settings: AppSettings) {
  return RESOLUTION_PRESETS.find((entry) => entry.id === settings.resolutionId) ?? RESOLUTION_PRESETS[1];
}

function describeError(error: unknown): string {
  const name = error instanceof DOMException ? error.name : '';
  if (name === 'NotAllowedError' || name === 'SecurityError') {
    return 'Camera permission was blocked. Allow camera access in your browser settings, then try again.';
  }
  if (name === 'NotFoundError' || name === 'OverconstrainedError') {
    return 'No compatible camera was found for these settings. Try another lens or resolution.';
  }
  if (name === 'NotReadableError') {
    return 'The camera is busy in another application. Close it and try again.';
  }
  if (!window.isSecureContext) {
    return 'Camera access requires HTTPS or localhost. Open this page on a secure origin.';
  }
  return error instanceof Error ? error.message : 'Unable to start the camera.';
}

function videoConstraints(settings: AppSettings): MediaTrackConstraints {
  const preset = resolutionFor(settings);
  const base: MediaTrackConstraints = {
    width: { ideal: preset.width },
    height: { ideal: preset.height },
    frameRate: { ideal: settings.fps, max: settings.fps },
    aspectRatio: { ideal: 16 / 9 },
  };
  if (settings.cameraDeviceId) return { ...base, deviceId: { exact: settings.cameraDeviceId } };
  return { ...base, facingMode: { ideal: settings.facing } };
}

function audioConstraints(settings: AppSettings): MediaTrackConstraints {
  return {
    echoCancellation: settings.echoCancellation,
    noiseSuppression: settings.noiseSuppression,
    autoGainControl: settings.autoGainControl,
    channelCount: { ideal: 1 },
    ...(settings.audioDeviceId ? { deviceId: { exact: settings.audioDeviceId } } : {}),
  };
}

function readCapabilities(track: MediaStreamTrack | null): CameraCapabilities {
  if (!track || typeof track.getCapabilities !== 'function') return {};
  try {
    return track.getCapabilities() as CameraCapabilities;
  } catch {
    return {};
  }
}

function readSnapshot(track: MediaStreamTrack | null): CameraSnapshot | null {
  if (!track) return null;
  const settings = track.getSettings();
  return {
    width: settings.width ?? 0,
    height: settings.height ?? 0,
    frameRate: settings.frameRate ?? 0,
    deviceId: settings.deviceId ?? '',
    facingMode: settings.facingMode ?? '',
  };
}

export function useCamera(
  settings: AppSettings,
  patchSettings: (patch: Partial<AppSettings>) => void,
): UseCameraResult {
  const [stream, setStream] = useState<MediaStream | null>(null);
  const [videoTrack, setVideoTrack] = useState<MediaStreamTrack | null>(null);
  const [audioTrack, setAudioTrack] = useState<MediaStreamTrack | null>(null);
  const [devices, setDevices] = useState<MediaDeviceInfo[]>([]);
  const [audioDevices, setAudioDevices] = useState<MediaDeviceInfo[]>([]);
  const [capabilities, setCapabilities] = useState<CameraCapabilities>({});
  const [snapshot, setSnapshot] = useState<CameraSnapshot | null>(null);
  const [status, setStatus] = useState<CameraStatus>('idle');
  const [error, setError] = useState<string | null>(null);
  const [warning, setWarning] = useState<string | null>(null);
  const [torchOn, setTorchOn] = useState(false);
  const [zoom, setZoomState] = useState(1);
  const [focusMode, setFocusModeState] = useState('continuous');
  const [exposureCompensation, setExposureCompensationState] = useState(0);
  const [exposureMode, setExposureModeState] = useState('continuous');
  const [whiteBalanceMode, setWhiteBalanceModeState] = useState('continuous');
  const [audioLevel, setAudioLevel] = useState(0);

  const settingsRef = useRef(settings);
  settingsRef.current = settings;
  const streamRef = useRef<MediaStream | null>(null);
  const videoRef = useRef<MediaStreamTrack | null>(null);
  const audioRef = useRef<MediaStreamTrack | null>(null);
  const generationRef = useRef(0);
  const startedRef = useRef(false);
  const audioContextRef = useRef<AudioContext | null>(null);
  const analyserFrameRef = useRef<number | null>(null);
  const firstVideoEffect = useRef(true);
  const firstAudioEffect = useRef(true);

  const stopAudioMeter = useCallback(() => {
    if (analyserFrameRef.current !== null) cancelAnimationFrame(analyserFrameRef.current);
    analyserFrameRef.current = null;
    if (audioContextRef.current) {
      void audioContextRef.current.close().catch(() => undefined);
      audioContextRef.current = null;
    }
    setAudioLevel(0);
  }, []);

  const startAudioMeter = useCallback(
    (track: MediaStreamTrack) => {
      stopAudioMeter();
      try {
        const AudioContextClass =
          window.AudioContext ??
          (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
        if (!AudioContextClass) return;
        const context = new AudioContextClass();
        audioContextRef.current = context;
        const unlock = () => {
          if (context.state === 'suspended') void context.resume().catch(() => undefined);
        };
        unlock();
        document.addEventListener('pointerdown', unlock, { once: true });
        const source = context.createMediaStreamSource(new MediaStream([track]));
        const analyser = context.createAnalyser();
        analyser.fftSize = 512;
        analyser.smoothingTimeConstant = 0.75;
        source.connect(analyser);
        const data = new Uint8Array(analyser.fftSize);
        let last = 0;
        const tick = (time: number) => {
          if (time - last > 55) {
            analyser.getByteTimeDomainData(data);
            let sum = 0;
            for (const value of data) {
              const normalized = (value - 128) / 128;
              sum += normalized * normalized;
            }
            const rms = Math.sqrt(sum / data.length);
            setAudioLevel(clamp(rms * 2.6, 0, 1));
            last = time;
          }
          analyserFrameRef.current = requestAnimationFrame(tick);
        };
        analyserFrameRef.current = requestAnimationFrame(tick);
      } catch {
        // Meters are optional.
      }
    },
    [stopAudioMeter],
  );

  const refreshDevices = useCallback(async () => {
    try {
      const list = await navigator.mediaDevices.enumerateDevices();
      setDevices(list.filter((device) => device.kind === 'videoinput'));
      setAudioDevices(list.filter((device) => device.kind === 'audioinput'));
    } catch {
      setDevices([]);
      setAudioDevices([]);
    }
  }, []);

  const restartVideo = useCallback(async () => {
    if (!navigator.mediaDevices?.getUserMedia) {
      setStatus('error');
      setError(describeError(new Error('Camera APIs are not available in this browser.')));
      return;
    }
    const generation = ++generationRef.current;
    if (!videoRef.current) setStatus('requesting');
    setError(null);
    try {
      let media: MediaStream;
      try {
        media = await navigator.mediaDevices.getUserMedia({ video: videoConstraints(settingsRef.current), audio: false });
      } catch (failure) {
        // A previously granted device id may no longer exist after a lens change.
        if (settingsRef.current.cameraDeviceId) {
          media = await navigator.mediaDevices.getUserMedia({
            video: { facingMode: { ideal: settingsRef.current.facing } },
            audio: false,
          });
        } else {
          throw failure;
        }
      }
      if (generation !== generationRef.current) {
        media.getTracks().forEach((track) => track.stop());
        return;
      }
      const nextVideo = media.getVideoTracks()[0] ?? null;
      if (!nextVideo) throw new Error('The camera did not provide a video track.');
      const previousVideo = videoRef.current;
      const nextStream = new MediaStream([nextVideo, ...(audioRef.current ? [audioRef.current] : [])]);
      videoRef.current = nextVideo;
      streamRef.current = nextStream;
      setVideoTrack(nextVideo);
      setStream(nextStream);
      setCapabilities(readCapabilities(nextVideo));
      setSnapshot(readSnapshot(nextVideo));
      const trackSettings = nextVideo.getSettings();
      setZoomState(trackSettings.zoom ?? 1);
      setTorchOn(trackSettings.torch ?? false);
      setStatus('ready');
      if (previousVideo && previousVideo !== nextVideo) previousVideo.stop();
      await refreshDevices();
    } catch (failure) {
      if (generation !== generationRef.current) return;
      setStatus(videoRef.current ? 'ready' : 'error');
      const message = describeError(failure);
      if (videoRef.current) setWarning(message);
      else setError(message);
    }
  }, [refreshDevices]);

  const configureAudio = useCallback(async () => {
    const current = settingsRef.current;
    if (!current.audioEnabled) {
      if (audioRef.current) {
        audioRef.current.stop();
        audioRef.current = null;
        setAudioTrack(null);
        const next = new MediaStream(videoRef.current ? [videoRef.current] : []);
        streamRef.current = next;
        setStream(next);
      }
      stopAudioMeter();
      return;
    }
    if (audioRef.current) {
      const activeDevice = audioRef.current.getSettings().deviceId;
      if (current.audioDeviceId && activeDevice && activeDevice !== current.audioDeviceId) {
        audioRef.current.stop();
        audioRef.current = null;
        setAudioTrack(null);
      } else {
        try {
          await audioRef.current.applyConstraints(audioConstraints(current) as MediaTrackConstraints);
        } catch {
          // Constraint support varies; existing audio remains valid.
        }
        return;
      }
    }
    try {
      const media = await navigator.mediaDevices.getUserMedia({ audio: audioConstraints(current), video: false });
      const track = media.getAudioTracks()[0];
      if (!track) return;
      audioRef.current = track;
      setAudioTrack(track);
      const next = new MediaStream([...(videoRef.current ? [videoRef.current] : []), track]);
      streamRef.current = next;
      setStream(next);
      startAudioMeter(track);
    } catch {
      setWarning('Microphone unavailable. The camera can still stream without audio.');
    }
  }, [startAudioMeter, stopAudioMeter]);

  const start = useCallback(async () => {
    if (startedRef.current && videoRef.current) return;
    startedRef.current = true;
    await restartVideo();
    await configureAudio();
  }, [configureAudio, restartVideo]);

  const stop = useCallback(() => {
    startedRef.current = false;
    generationRef.current += 1;
    stopAudioMeter();
    videoRef.current?.stop();
    audioRef.current?.stop();
    for (const track of streamRef.current?.getTracks() ?? []) track.stop();
    videoRef.current = null;
    audioRef.current = null;
    streamRef.current = null;
    setVideoTrack(null);
    setAudioTrack(null);
    setStream(null);
    setSnapshot(null);
    setStatus('idle');
    setDevices([]);
    setTorchOn(false);
    setCapabilities({});
  }, [stopAudioMeter]);

  useEffect(() => {
    void start();
    return () => {
      generationRef.current += 1;
      stopAudioMeter();
      videoRef.current?.stop();
      audioRef.current?.stop();
      videoRef.current = null;
      audioRef.current = null;
      streamRef.current = null;
    };
    // The camera is started exactly once for this hook instance.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  useEffect(() => {
    if (firstVideoEffect.current) {
      firstVideoEffect.current = false;
      return;
    }
    if (startedRef.current) void restartVideo();
  }, [settings.resolutionId, settings.fps, settings.cameraDeviceId, settings.facing, restartVideo]);

  useEffect(() => {
    if (firstAudioEffect.current) {
      firstAudioEffect.current = false;
      return;
    }
    if (startedRef.current) void configureAudio();
  }, [
    settings.audioEnabled,
    settings.audioDeviceId,
    settings.noiseSuppression,
    settings.echoCancellation,
    settings.autoGainControl,
    configureAudio,
  ]);

  useEffect(() => {
    const handler = () => void refreshDevices();
    navigator.mediaDevices?.addEventListener?.('devicechange', handler);
    return () => navigator.mediaDevices?.removeEventListener?.('devicechange', handler);
  }, [refreshDevices]);

  const switchCamera = useCallback(() => {
    const list = devices;
    if (list.length > 1) {
      const current = videoRef.current?.getSettings().deviceId;
      const index = list.findIndex((device) => device.deviceId === current);
      const next = list[(index + 1) % list.length]!;
      patchSettings({ cameraDeviceId: next.deviceId, facing: settingsRef.current.facing === 'environment' ? 'user' : 'environment' });
      return;
    }
    patchSettings({
      cameraDeviceId: null,
      facing: settingsRef.current.facing === 'environment' ? 'user' : 'environment',
    });
  }, [devices, patchSettings]);

  const selectDevice = useCallback(
    (deviceId: string) => {
      const info = devices.find((device) => device.deviceId === deviceId);
      const isFront = /front|facetime|user/i.test(info?.label ?? '');
      patchSettings({ cameraDeviceId: deviceId || null, facing: isFront ? 'user' : 'environment' });
    },
    [devices, patchSettings],
  );

  const selectAudioDevice = useCallback(
    (deviceId: string) => {
      patchSettings({ audioDeviceId: deviceId || null });
    },
    [patchSettings],
  );

  const setTorch = useCallback(async (on: boolean) => {
    const track = videoRef.current;
    if (!track) return;
    try {
      await track.applyConstraints({ advanced: [{ torch: on } as unknown as MediaTrackConstraintSet] });
      setTorchOn(on);
    } catch {
      setWarning('This browser camera does not expose flashlight control.');
      setTorchOn(false);
    }
  }, []);

  const setZoom = useCallback(async (value: number) => {
    const track = videoRef.current;
    if (!track) return;
    const range = readCapabilities(track).zoom;
    if (!range) {
      setWarning('Browser camera zoom is not exposed. Use the native app for optical lens switching.');
      return;
    }
    const next = clamp(value, range.min, range.max);
    try {
      await track.applyConstraints({ advanced: [{ zoom: next } as unknown as MediaTrackConstraintSet] });
      setZoomState(next);
    } catch {
      setWarning('The camera could not apply this zoom level.');
    }
  }, []);

  const setFocus = useCallback(async (mode: string) => {
    const track = videoRef.current;
    if (!track) return;
    try {
      await track.applyConstraints({ advanced: [{ focusMode: mode } as unknown as MediaTrackConstraintSet] });
      setFocusModeState(mode);
    } catch {
      setWarning('Focus mode is not adjustable in this browser.');
    }
  }, []);

  const focusAt = useCallback(async (x: number, y: number) => {
    const track = videoRef.current;
    if (!track) return false;
    const caps = readCapabilities(track);
    if (!caps.focusMode?.length) {
      setWarning('Tap-to-focus is not exposed by this browser camera. Use the native app for full control.');
      return false;
    }
    try {
      await track.applyConstraints({
        advanced: [
          {
            focusMode: caps.focusMode.includes('single-shot') ? 'single-shot' : 'continuous',
            pointsOfInterest: [{ x, y }],
          } as unknown as MediaTrackConstraintSet,
        ],
      });
      return true;
    } catch {
      setWarning('The camera could not focus at that point.');
      return false;
    }
  }, []);

  const setExposureCompensation = useCallback(async (value: number) => {
    const track = videoRef.current;
    if (!track) return;
    const range = readCapabilities(track).exposureCompensation;
    if (!range) {
      setWarning('Exposure compensation is not exposed by this browser camera.');
      return;
    }
    const next = clamp(value, range.min, range.max);
    try {
      await track.applyConstraints({
        advanced: [{ exposureCompensation: next } as unknown as MediaTrackConstraintSet],
      });
      setExposureCompensationState(next);
    } catch {
      setWarning('The camera rejected that exposure change.');
    }
  }, []);

  const setExposureMode = useCallback(async (mode: string) => {
    const track = videoRef.current;
    if (!track) return;
    try {
      await track.applyConstraints({ advanced: [{ exposureMode: mode } as unknown as MediaTrackConstraintSet] });
      setExposureModeState(mode);
    } catch {
      setWarning('Exposure lock is not exposed by this browser camera.');
    }
  }, []);

  const setWhiteBalanceMode = useCallback(async (mode: string) => {
    const track = videoRef.current;
    if (!track) return;
    try {
      await track.applyConstraints({ advanced: [{ whiteBalanceMode: mode } as unknown as MediaTrackConstraintSet] });
      setWhiteBalanceModeState(mode);
    } catch {
      setWarning('White balance is not adjustable in this browser.');
    }
  }, []);

  const zoomRange = useMemo(() => {
    const raw = capabilities.zoom;
    if (!raw) return { min: 1, max: 1, step: 0.1 };
    return { min: raw.min, max: raw.max, step: raw.step ?? 0.1 };
  }, [capabilities.zoom]);

  return {
    stream,
    videoTrack,
    audioTrack,
    devices,
    audioDevices,
    capabilities,
    snapshot,
    status,
    error,
    warning,
    torchSupported: Boolean(capabilities.torch),
    torchOn,
    zoomSupported: Boolean(capabilities.zoom),
    zoom,
    zoomRange,
    focusSupported: Boolean(capabilities.focusMode?.length),
    focusMode,
    exposureSupported: Boolean(capabilities.exposureCompensation),
    exposureCompensation,
    exposureMode,
    whiteBalanceMode,
    wbSupported: Boolean(capabilities.whiteBalanceMode?.length),
    audioLevel,
    start,
    stop,
    switchCamera,
    selectDevice,
    selectAudioDevice,
    setTorch,
    setZoom,
    setFocus,
    focusAt,
    setExposureCompensation,
    setExposureMode,
    setWhiteBalanceMode,
    clearWarning: () => setWarning(null),
  };
}
