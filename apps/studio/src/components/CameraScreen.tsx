import { useEffect, useMemo, useRef, useState, type MouseEvent as ReactMouseEvent, type RefObject, type TouchEvent } from 'react';
import {
  Activity,
  Aperture,
  Battery,
  Camera,
  ChevronRight,
  Crosshair,
  Disc3,
  Focus,
  Gauge,
  Grid3X3,
  Image as ImageIcon,
  Link2,
  Maximize2,
  Mic,
  MicOff,
  Pause,
  Play,
  Radio,
  RadioTower,
  RotateCcw,
  ScanLine,
  Settings2,
  Shield,
  SlidersHorizontal,
  Square,
  Sun,
  SwitchCamera,
  Users,
  Wifi,
  Zap,
} from 'lucide-react';
import type { UseCameraResult } from '../hooks/useCamera.ts';
import type { UseBroadcasterResult } from '../hooks/useBroadcaster.ts';
import type { AppSettings } from '../lib/settings.ts';
import { formatBitrate, formatDuration, resolutionLabel } from '../lib/format.ts';
import { Badge } from './ui/badge.tsx';
import { Button } from './ui/button.tsx';
import { Card, CardContent, CardHeader, CardTitle } from './ui/card.tsx';
import { Separator } from './ui/separator.tsx';
import { Slider } from './ui/slider.tsx';
import { Tooltip, TooltipContent, TooltipTrigger } from './ui/tooltip.tsx';
import { Modal, Segmented, Toggle } from './ui.tsx';
import type { ToastTone } from '../hooks/useToast.ts';

interface Props {
  camera: UseCameraResult;
  broadcaster: UseBroadcasterResult;
  settings: AppSettings;
  patchSettings: (patch: Partial<AppSettings>) => void;
  videoRef: RefObject<HTMLVideoElement>;
  battery: { level: number | null; charging: boolean; supported: boolean };
  capturing: boolean;
  lastThumbUrl: string | null;
  onCapture: () => void;
  onOpenConnections: () => void;
  onOpenGallery: () => void;
  onOpenSettings: () => void;
  toast: (message: string, tone?: ToastTone) => void;
}

function timecode(totalSeconds: number, fps: number): string {
  const rate = Math.max(1, Math.round(fps || 30));
  const frames = Math.floor(totalSeconds * rate);
  const ff = frames % rate;
  const totalSec = Math.floor(frames / rate);
  const hh = Math.floor(totalSec / 3600);
  const mm = Math.floor((totalSec % 3600) / 60);
  const ss = totalSec % 60;
  return [hh, mm, ss, ff].map((n) => String(n).padStart(2, '0')).join(':');
}

function statusLabel(broadcaster: UseBroadcasterResult): string {
  switch (broadcaster.phase) {
    case 'live':
      return 'ON AIR';
    case 'paused':
      return 'PAUSED';
    case 'starting':
      return 'CONNECTING';
    case 'reconnecting':
      return 'RECONNECTING';
    case 'error':
      return 'OFFLINE';
    default:
      return 'STANDBY';
  }
}

function statusVariant(broadcaster: UseBroadcasterResult): 'live' | 'warning' | 'destructive' | 'outline' {
  if (broadcaster.phase === 'live') return 'live';
  if (broadcaster.phase === 'paused' || broadcaster.phase === 'starting' || broadcaster.phase === 'reconnecting') return 'warning';
  if (broadcaster.phase === 'error') return 'destructive';
  return 'outline';
}

function useDeviceLevel(enabled: boolean) {
  const [angle, setAngle] = useState(0);
  const [active, setActive] = useState(false);
  useEffect(() => {
    if (!enabled) {
      setActive(false);
      return;
    }
    let gotEvent = false;
    const handler = (event: DeviceOrientationEvent) => {
      const orientation = window.screen.orientation?.angle ?? 0;
      const raw = orientation === 90 || orientation === 270 ? (event.beta ?? 0) : (event.gamma ?? 0);
      const normalized = Math.max(-20, Math.min(20, raw));
      setAngle(normalized);
      setActive(Math.abs(normalized) < 2.5);
      gotEvent = true;
    };
    window.addEventListener('deviceorientation', handler);
    return () => {
      window.removeEventListener('deviceorientation', handler);
      if (!gotEvent) setActive(false);
    };
  }, [enabled]);
  return { angle, level: active };
}

function Metric({ label, value, accent = false }: { label: string; value: string; accent?: boolean }) {
  return (
    <div className="pro-metric">
      <span className="pro-metric__label">{label}</span>
      <span className={`pro-metric__value ${accent ? 'text-primary' : ''}`}>{value}</span>
    </div>
  );
}

function ToolButton({
  label,
  active = false,
  onClick,
  children,
}: {
  label: string;
  active?: boolean;
  onClick: () => void;
  children: React.ReactNode;
}) {
  return (
    <Tooltip>
      <TooltipTrigger asChild>
        <Button
          type="button"
          variant={active ? 'camera-active' : 'camera'}
          size="camera"
          aria-label={label}
          onClick={(event) => {
            event.stopPropagation();
            onClick();
          }}
        >
          {children}
        </Button>
      </TooltipTrigger>
      <TooltipContent side="left">{label}</TooltipContent>
    </Tooltip>
  );
}

export function CameraScreen({
  camera,
  broadcaster,
  settings,
  patchSettings,
  videoRef,
  battery,
  capturing,
  lastThumbUrl,
  onCapture,
  onOpenConnections,
  onOpenGallery,
  onOpenSettings,
  toast,
}: Props) {
  const [focusRing, setFocusRing] = useState<{ x: number; y: number; key: number } | null>(null);
  const [controlsOpen, setControlsOpen] = useState(false);
  const [showHint, setShowHint] = useState(true);
  const pinch = useRef<{ distance: number; zoom: number } | null>(null);
  const level = useDeviceLevel(settings.level);
  const isLive = broadcaster.phase === 'live' || broadcaster.phase === 'paused' || broadcaster.phase === 'reconnecting';
  const fps = camera.snapshot?.frameRate || settings.fps;
  const liveTime = timecode(broadcaster.elapsedSeconds, fps);
  const lensLabel = useMemo(() => {
    const label = camera.devices.find((device) => device.deviceId === camera.snapshot?.deviceId)?.label;
    if (label) return label.replace(/\s*\(.*?\)\s*/g, ' ').replace(/camera\s*/i, '').trim().slice(0, 14) || 'PRIMARY';
    return settings.facing === 'environment' ? 'REAR' : 'FRONT';
  }, [camera.devices, camera.snapshot?.deviceId, settings.facing]);
  const audioLabel = camera.audioLevel > 0.82 ? 'HOT' : camera.audioLevel > 0.08 ? 'GOOD' : 'LOW';

  useEffect(() => {
    const video = videoRef.current;
    if (!video) return;
    if (video.srcObject !== camera.stream) video.srcObject = camera.stream;
    if (camera.stream) void video.play().catch(() => undefined);
  }, [camera.stream, videoRef]);

  useEffect(() => {
    const timer = window.setTimeout(() => setShowHint(false), 6000);
    return () => window.clearTimeout(timer);
  }, []);

  useEffect(() => {
    if (camera.warning) {
      toast(camera.warning, 'info');
      camera.clearWarning();
    }
  }, [camera, toast]);

  const zoomPresets = useMemo(() => {
    const { min, max } = camera.zoomRange;
    const values = new Set<number>([1]);
    if (min <= 0.6) values.add(0.5);
    if (max >= 2) values.add(2);
    if (max >= 3) values.add(3);
    return [...values].sort((a, b) => a - b);
  }, [camera.zoomRange]);

  const onStageTap = async (event: ReactMouseEvent<HTMLDivElement>) => {
    if (camera.status !== 'ready') return;
    const rect = event.currentTarget.getBoundingClientRect();
    const x = (event.clientX - rect.left) / rect.width;
    const y = (event.clientY - rect.top) / rect.height;
    setFocusRing({ x, y, key: Date.now() });
    window.setTimeout(() => setFocusRing((current) => (Date.now() - (current?.key ?? 0) > 850 ? null : current)), 950);
    await camera.focusAt(x, y);
  };

  const touchDistance = (event: TouchEvent) => {
    const [a, b] = [event.touches[0], event.touches[1]];
    if (!a || !b) return 0;
    return Math.hypot(a.clientX - b.clientX, a.clientY - b.clientY);
  };

  const onTouchStart = (event: TouchEvent<HTMLDivElement>) => {
    if (event.touches.length !== 2) return;
    if ((event.target as HTMLElement).closest('button')) return;
    pinch.current = { distance: touchDistance(event), zoom: camera.zoom };
  };

  const onTouchMove = (event: TouchEvent<HTMLDivElement>) => {
    if (event.touches.length !== 2 || !pinch.current || !camera.zoomSupported) return;
    event.preventDefault();
    const distance = touchDistance(event);
    if (!distance || !pinch.current.distance) return;
    void camera.setZoom(pinch.current.zoom * (distance / pinch.current.distance));
  };

  const startStream = async () => {
    if (camera.status !== 'ready') {
      toast('Camera is not ready yet.', 'error');
      return;
    }
    await broadcaster.start();
    if (broadcaster.phase === 'error' && broadcaster.error) toast(broadcaster.error, 'error');
  };

  const toggleStream = async () => {
    if (isLive) await broadcaster.stop();
    else await startStream();
  };

  const toggleGrid = () => patchSettings({ grid: settings.grid === 'off' ? 'thirds' : 'off' });
  const audioMuted = !settings.audioEnabled || camera.audioTrack?.enabled === false;
  const toggleAudio = () => {
    if (camera.audioTrack) {
      const next = !camera.audioTrack.enabled;
      camera.audioTrack.enabled = next;
      patchSettings({ audioEnabled: next });
      toast(next ? 'Microphone live' : 'Microphone muted', next ? 'success' : 'info');
      return;
    }
    patchSettings({ audioEnabled: !settings.audioEnabled });
    toast(settings.audioEnabled ? 'Microphone disabled' : 'Enabling microphone…', 'info');
  };

  return (
    <div className="screen screen--camera pro-app">
      <div className="camera-screen pro-camera">
        <div
          className={`camera-stage pro-stage ${settings.mirrorFront && (camera.snapshot?.facingMode === 'user' || settings.facing === 'user') ? 'camera-stage--mirror' : ''}`}
          onClick={(event) => void onStageTap(event)}
          onTouchStart={onTouchStart}
          onTouchMove={onTouchMove}
          onTouchEnd={() => { pinch.current = null; }}
        >
          <video ref={videoRef} autoPlay playsInline muted />
          <div className="camera-stage__scrim-top" />
          <div className="camera-stage__scrim-bottom" />
          <div className="pro-vignette" />

          {settings.grid !== 'off' ? <div className={`grid-overlay pro-grid ${settings.grid === 'crosshair' ? 'grid-overlay--center' : ''}`} /> : null}
          {settings.safeArea ? <div className="safe-overlay pro-safe" /> : null}
          {settings.level ? (
            <div className="level-overlay" data-level={level.level}>
              <div className="level-overlay__line" style={{ transform: `rotate(${level.angle}deg)` }} />
            </div>
          ) : null}
          {focusRing ? (
            <div key={focusRing.key} className="focus-ring pro-focus" style={{ left: `${focusRing.x * 100}%`, top: `${focusRing.y * 100}%` }} />
          ) : null}

          <div className="pro-hud">
            <div className="pro-hud__left">
              <div className="pro-brand">
                <Aperture size={15} strokeWidth={1.8} className="text-primary" />
                <span>CamLink</span>
                <span className="pro-brand__mode">CAM</span>
              </div>
              <div className="pro-metrics">
                <Metric label="LENS" value={lensLabel} />
                <Metric label="FPS" value={`${Math.round(fps)}`} />
                <Metric label="RES" value={camera.snapshot ? `${camera.snapshot.width}×${camera.snapshot.height}` : resolutionLabel(settings.resolutionId)} />
                <Metric label="ZOOM" value={camera.zoomSupported ? `${camera.zoom.toFixed(1)}×` : 'FIXED'} />
                <span className="pro-mobile-batt"><Metric label="BATT" value={battery.level === null ? '—' : `${battery.level}%`} /></span>
              </div>
            </div>

            <div className="pro-hud__center">
              <span className="pro-rec-dot" data-live={broadcaster.phase === 'live'} />
              <span className="pro-timecode">{liveTime}</span>
              <Badge variant={statusVariant(broadcaster)}>{statusLabel(broadcaster)}</Badge>
            </div>

            <div className="pro-hud__right">
              <div className="pro-metrics pro-metrics--right">
                {isLive ? <Metric label="RTT" value={`${broadcaster.diagnostics.rttMs || '—'}ms`} /> : null}
                <Metric label="BATT" value={battery.level === null ? '—' : `${battery.level}%`} accent={battery.level !== null && battery.level < 20} />
              </div>
              <Button variant="camera" size="camera-sm" aria-label="Open settings" onClick={onOpenSettings}>
                <Settings2 />
              </Button>
            </div>
          </div>

          <div className="pro-toolrail">
            <ToolButton label="Switch camera" onClick={camera.switchCamera}><SwitchCamera /></ToolButton>
            <ToolButton label={camera.torchOn ? 'Torch on' : 'Torch'} active={camera.torchOn} onClick={() => void camera.setTorch(!camera.torchOn).catch(() => toast('Torch is not available in this browser.', 'info'))}>
              <Zap />
            </ToolButton>
            <ToolButton label="Camera controls" onClick={() => setControlsOpen(true)}><SlidersHorizontal /></ToolButton>
            <ToolButton label="Grid" active={settings.grid !== 'off'} onClick={toggleGrid}><Grid3X3 /></ToolButton>
            <Separator orientation="vertical" className="mx-auto h-5 bg-white/10" />
            <ToolButton label="Connection panel" onClick={onOpenConnections}><Link2 /></ToolButton>
          </div>

          {camera.zoomSupported ? (
            <div className="pro-zoom" onClick={(event) => event.stopPropagation()}>
              {zoomPresets.map((value) => (
                <button
                  key={value}
                  type="button"
                  className="pro-zoom__item"
                  data-active={Math.abs(camera.zoom - value) < 0.12}
                  onClick={() => void camera.setZoom(value)}
                  aria-label={`Zoom ${value} times`}
                >
                  {value}×
                </button>
              ))}
            </div>
          ) : null}

          {isLive && broadcaster.phase === 'paused' ? (
            <div className="pro-stage-hint"><Pause size={13} /> Stream paused · receivers hold the last frame</div>
          ) : showHint && camera.status === 'ready' && !isLive ? (
            <div className="pro-stage-hint"><Focus size={13} /> Tap to focus · pinch to zoom</div>
          ) : null}

          {camera.status === 'requesting' || camera.status === 'idle' ? (
            <div className="camera-stage__permission">
              <div className="permission-card pro-state-card">
                <span className="pro-state-icon"><Activity className="animate-pulse" /></span>
                <div>
                  <strong>Starting camera</strong>
                  <p className="muted small">Allow camera access to open the viewfinder.</p>
                </div>
              </div>
            </div>
          ) : null}

          {camera.status === 'error' ? (
            <div className="camera-stage__permission">
              <div className="permission-card pro-state-card">
                <span className="pro-state-icon pro-state-icon--error"><Camera className="opacity-60" /></span>
                <div>
                  <strong>Camera unavailable</strong>
                  <p className="muted small">{camera.error}</p>
                </div>
                <Button variant="default" size="sm" onClick={() => void camera.start()}>
                  <RotateCcw data-icon="inline-start" /> Try again
                </Button>
              </div>
            </div>
          ) : null}

        </div>

        <div className="pro-console">
          <div className="pro-console__status">
            <div className="pro-console__left">
              <Badge variant={statusVariant(broadcaster)}>
                <span className="pro-status-dot" data-live={broadcaster.phase === 'live'} />
                {statusLabel(broadcaster)}
              </Badge>
              <span className="pro-console__divider" />
              <span className="pro-console__mono pro-console__time">{timecode(broadcaster.elapsedSeconds, fps)}</span>
              <span className="pro-console__mono pro-console__bitrate">{isLive ? `${broadcaster.diagnostics.bitrateKbps || 0} kbps` : formatBitrate(settings.bitrateKbps)}</span>
              {isLive ? <span className="pro-console__mono"><Users size={11} /> {broadcaster.viewers}</span> : null}
            </div>
            <div className="pro-console__right">
              <span className="pro-level" aria-label={`Audio level ${audioLabel}`}>
                <span className="pro-level__meter">
                  <span className="pro-level__fill" style={{ width: `${Math.max(4, camera.audioLevel * 100)}%` }} />
                </span>
                <span className="pro-level__label">{audioMuted ? 'MUTED' : audioLabel}</span>
              </span>
              <span className="pro-console__mono pro-network"><Wifi size={11} /> {broadcaster.diagnostics.network}</span>
            </div>
          </div>

          <div className="pro-transport">
            <Button variant="camera" size="camera" className="pro-media-button" onClick={onOpenGallery} aria-label="Open media">
              {lastThumbUrl ? <img src={lastThumbUrl} alt="" className="pro-media-thumb" /> : <ImageIcon />}
            </Button>
            <Button variant="camera" size="camera" onClick={onCapture} disabled={camera.status !== 'ready' || capturing} aria-label="Capture photo" className="pro-photo-button">
              <span className="pro-shutter-ring" data-capturing={capturing} />
            </Button>
            <button type="button" className="pro-live-button" data-live={isLive} onClick={() => void toggleStream()} disabled={broadcaster.phase === 'starting'}>
              <span className="pro-live-button__core">
                {isLive ? <Square size={20} fill="currentColor" /> : <Disc3 size={24} />}
              </span>
              <span className="pro-live-button__label">{isLive ? 'END' : 'LIVE'}</span>
            </button>
            <Button variant="camera" size="camera" onClick={() => setControlsOpen(true)} aria-label="Camera controls">
              <Crosshair />
            </Button>
            <Button variant="camera" size="camera" onClick={onOpenConnections} aria-label="Connection panel" className="pro-connect-button">
              <RadioTower />
            </Button>
          </div>

          <div className="pro-quick">
            <button type="button" className="pro-quick__item" data-active={!audioMuted} onClick={toggleAudio}>
              {audioMuted ? <MicOff size={14} /> : <Mic size={14} />}
              <span>AUDIO</span>
            </button>
            <button type="button" className="pro-quick__item" data-active={camera.focusSupported} onClick={() => setControlsOpen(true)}>
              <Focus size={14} />
              <span>FOCUS</span>
            </button>
            <button type="button" className="pro-quick__item" data-active={camera.exposureSupported} onClick={() => setControlsOpen(true)}>
              <Sun size={14} />
              <span>EXPOSURE</span>
            </button>
            <button type="button" className="pro-quick__item" data-active={settings.grid !== 'off'} onClick={toggleGrid}>
              <Grid3X3 size={14} />
              <span>GRID</span>
            </button>
            <button type="button" className="pro-quick__item" data-active={settings.safeArea} onClick={() => patchSettings({ safeArea: !settings.safeArea })}>
              <Shield size={14} />
              <span>SAFE</span>
            </button>
            <button type="button" className="pro-quick__item" data-active={settings.level} onClick={() => patchSettings({ level: !settings.level })}>
              <Gauge size={14} />
              <span>LEVEL</span>
            </button>
            <button type="button" className="pro-quick__item" onClick={() => setControlsOpen(true)}>
              <ScanLine size={14} />
              <span>TOOLS</span>
            </button>
          </div>
        </div>

        <Modal open={controlsOpen} onClose={() => setControlsOpen(false)} title="Camera controls">
          <div className="pro-controls">
            <div className="pro-controls__group">
              <div className="pro-controls__label"><span>Zoom</span><span className="pro-controls__value">{camera.zoomSupported ? `${camera.zoom.toFixed(1)}×` : 'Unavailable'}</span></div>
              {camera.zoomSupported ? (
                <Slider
                  min={camera.zoomRange.min}
                  max={camera.zoomRange.max}
                  step={camera.zoomRange.step}
                  value={[camera.zoom]}
                  onValueChange={(next) => { const value = next[0]; if (value !== undefined) void camera.setZoom(value); }}
                />
              ) : (
                <p className="pro-controls__note">This browser camera does not expose optical or digital zoom. Native builds use the device lens range.</p>
              )}
            </div>

            <div className="pro-controls__group">
              <div className="pro-controls__label"><span>Focus</span><span className="pro-controls__value">{camera.focusSupported ? camera.focusMode : 'Unavailable'}</span></div>
              {camera.focusSupported ? (
                <Segmented
                  ariaLabel="Focus mode"
                  value={camera.focusMode === 'manual' ? 'manual' : 'continuous'}
                  onChange={(value) => void camera.setFocus(value)}
                  options={[
                    { value: 'continuous', label: 'Continuous' },
                    { value: 'manual', label: 'Manual lock' },
                  ]}
                />
              ) : (
                <p className="pro-controls__note">Focus controls are not exposed by this browser camera.</p>
              )}
            </div>

            <div className="pro-controls__group">
              <div className="pro-controls__label"><span>Exposure</span><span className="pro-controls__value">{camera.exposureSupported ? `${camera.exposureCompensation.toFixed(1)} EV` : 'Unavailable'}</span></div>
              {camera.exposureSupported ? (
                <Slider
                  min={camera.capabilities.exposureCompensation?.min ?? -3}
                  max={camera.capabilities.exposureCompensation?.max ?? 3}
                  step={camera.capabilities.exposureCompensation?.step ?? 0.1}
                  value={[camera.exposureCompensation]}
                  onValueChange={(next) => { const value = next[0]; if (value !== undefined) void camera.setExposureCompensation(value); }}
                />
              ) : (
                <p className="pro-controls__note">Exposure compensation is unavailable in this browser.</p>
              )}
            </div>

            <div className="pro-controls__row">
              <div><strong>Exposure lock</strong><span>Freeze auto exposure when supported</span></div>
              <Toggle checked={camera.exposureMode === 'manual'} label="Exposure lock" onChange={(value) => void camera.setExposureMode(value ? 'manual' : 'continuous')} />
            </div>

            <div className="pro-controls__group">
              <div className="pro-controls__label"><span>White balance</span><span className="pro-controls__value">{camera.wbSupported ? camera.whiteBalanceMode : 'Unavailable'}</span></div>
              {camera.wbSupported ? (
                <Segmented
                  ariaLabel="White balance"
                  value={camera.whiteBalanceMode === 'manual' ? 'manual' : 'continuous'}
                  onChange={(value) => void camera.setWhiteBalanceMode(value)}
                  options={[
                    { value: 'continuous', label: 'Auto' },
                    { value: 'manual', label: 'Locked' },
                  ]}
                />
              ) : (
                <p className="pro-controls__note">White balance control is not exposed by this browser camera.</p>
              )}
            </div>

            <Separator className="bg-white/10" />

            {[
              { title: 'Rule-of-thirds grid', sub: 'Composition guides never appear in the clean feed.', value: settings.grid !== 'off', set: (value: boolean) => patchSettings({ grid: value ? 'thirds' : 'off' }) },
              { title: 'Safe-area guides', sub: 'Broadcast title-safe and action-safe borders.', value: settings.safeArea, set: (value: boolean) => patchSettings({ safeArea: value }) },
              { title: 'Horizontal level', sub: 'Uses the device motion sensor where available.', value: settings.level, set: (value: boolean) => patchSettings({ level: value }) },
              { title: 'Mirror front preview', sub: 'Preview only. The outgoing feed is never mirrored.', value: settings.mirrorFront, set: (value: boolean) => patchSettings({ mirrorFront: value }) },
            ].map((row) => (
              <div className="pro-controls__row" key={row.title}>
                <div><strong>{row.title}</strong><span>{row.sub}</span></div>
                <Toggle checked={row.value} label={row.title} onChange={row.set} />
              </div>
            ))}
          </div>
        </Modal>
      </div>

      <aside className="studio-sidebar pro-inspector">
        <div className="pro-inspector__head">
          <div className="flex flex-col gap-1">
            <span className="pro-inspector__eyebrow">Broadcast inspector</span>
            <span className="pro-inspector__title">{isLive ? 'On air' : 'Ready to roll'}</span>
          </div>
          <Badge variant={statusVariant(broadcaster)}>{statusLabel(broadcaster)}</Badge>
        </div>

        <Card className="border-white/10 bg-black/30">
          <CardHeader className="pb-2">
            <CardTitle className="pro-inspector__eyebrow">Timecode</CardTitle>
          </CardHeader>
          <CardContent className="pb-4">
            <div className="pro-inspector__timecode">{liveTime}</div>
            <div className="pro-inspector__sub">{formatDuration(broadcaster.elapsedSeconds)} elapsed</div>
          </CardContent>
        </Card>

        <div className="pro-inspector__grid">
          <div><span>VIEWERS</span><strong>{broadcaster.viewers}</strong></div>
          <div><span>BITRATE</span><strong>{isLive ? `${broadcaster.diagnostics.bitrateKbps || 0}` : formatBitrate(settings.bitrateKbps)}</strong></div>
          <div><span>RTT</span><strong>{broadcaster.diagnostics.rttMs || '—'} <small>ms</small></strong></div>
          <div><span>FPS</span><strong>{Math.round(broadcaster.diagnostics.fps || fps)}</strong></div>
          <div><span>CODEC</span><strong>{broadcaster.diagnostics.codec === '—' ? settings.codec : broadcaster.diagnostics.codec}</strong></div>
          <div><span>QUALITY</span><strong className="capitalize">{broadcaster.diagnostics.quality}</strong></div>
        </div>

        {broadcaster.session ? (
          <Card className="border-primary/20 bg-primary/[0.04]">
            <CardHeader className="pb-2">
              <CardTitle className="pro-inspector__eyebrow">Browser source</CardTitle>
            </CardHeader>
            <CardContent className="flex flex-col gap-2 pb-4">
              <div className="truncate font-mono text-[10px] text-muted-foreground">{broadcaster.session.viewerUrl}</div>
              <Button variant="camera" size="sm" className="w-full justify-between" onClick={onOpenConnections}>
                Connection panel <ChevronRight />
              </Button>
            </CardContent>
          </Card>
        ) : (
          <Card className="border-white/10 bg-black/30">
            <CardContent className="flex flex-col gap-3 pt-4">
              <p className="text-xs leading-relaxed text-muted-foreground">Go live to generate a Browser Source URL for OBS, vMix, Wirecast or Streamlabs.</p>
              <Button variant="default" size="sm" onClick={() => void startStream()}>
                <Radio /> Go live
              </Button>
            </CardContent>
          </Card>
        )}

        {isLive ? (
          <div className="pro-inspector__actions">
            <Button variant="outline" size="sm" onClick={() => void (broadcaster.phase === 'paused' ? broadcaster.resume() : broadcaster.pause())} disabled={broadcaster.phase === 'reconnecting' || broadcaster.phase === 'starting'}>
              {broadcaster.phase === 'paused' ? <Play /> : <Pause />}
              {broadcaster.phase === 'paused' ? 'Resume' : 'Pause'}
            </Button>
            <Button variant="camera" size="sm" onClick={onOpenConnections}>
              <Link2 /> Link
            </Button>
          </div>
        ) : null}

        <Separator className="bg-white/10" />

        <div className="pro-inspector__eyebrow">Outputs</div>
        <div className="pro-output-list">
          <div><Link2 /><span>Browser Source</span><Badge variant={isLive ? 'success' : 'outline'}>{isLive ? 'Ready' : 'Idle'}</Badge></div>
          <div><RadioTower /><span>NDI</span><Badge variant="outline">Native</Badge></div>
          <div><Maximize2 /><span>Clean HDMI</span><Badge variant="outline">Native</Badge></div>
        </div>

        <div className="pro-inspector__eyebrow">Camera</div>
        <div className="pro-camera-facts">
          <div><span>LENS</span><strong>{lensLabel}</strong></div>
          <div><span>FRAME</span><strong>{camera.snapshot ? `${camera.snapshot.width}×${camera.snapshot.height}` : '—'}</strong></div>
          <div><span>AUDIO</span><strong>{audioMuted ? 'Muted' : audioLabel}</strong></div>
          <div><span>BATTERY</span><strong>{battery.level === null ? '—' : `${battery.level}%`}</strong></div>
        </div>
        <Button variant="camera" size="sm" className="w-full justify-between" onClick={onOpenSettings}>
          Camera settings <ChevronRight />
        </Button>
      </aside>
    </div>
  );
}
