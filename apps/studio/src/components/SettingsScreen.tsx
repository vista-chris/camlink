import { useEffect, useMemo, useState, type ReactNode } from 'react';
import { FRAME_RATES, RESOLUTION_PRESETS } from '../../../../shared/protocol.ts';
import type { UseCameraResult } from '../hooks/useCamera.ts';
import type { UseBroadcasterResult } from '../hooks/useBroadcaster.ts';
import type { AppSettings, GridMode, CodecPreference } from '../lib/settings.ts';
import { DEFAULT_SETTINGS } from '../lib/settings.ts';
import { formatBitrate, formatBytes, resolutionLabel } from '../lib/format.ts';
import { Banner, Field, Modal, Segmented, SettingRow, Toggle } from './ui.tsx';
import { Badge } from './ui/badge.tsx';
import { Button } from './ui/button.tsx';
import { StudioPage } from './StudioChrome.tsx';
import { Icon, type IconName } from './Icons.tsx';
import type { ToastTone } from '../hooks/useToast.ts';

export interface ServerHealth {
  status: string;
  version: string;
  protocolVersion: number;
  activeSessions: number;
  turnConfigured: boolean;
}

interface Props {
  settings: AppSettings;
  patchSettings: (patch: Partial<AppSettings>) => void;
  camera: UseCameraResult;
  broadcaster: UseBroadcasterResult;
  health: ServerHealth | null;
  galleryBytes: number;
  galleryCount: number;
  onClearGallery: () => Promise<void>;
  onResetSettings: () => void;
  toast: (message: string, tone?: ToastTone) => void;
}

const sectionIcons: Record<string, IconName> = {
  camera: 'camera',
  quality: 'film',
  streaming: 'radio',
  ndi: 'ndi',
  hdmi: 'monitor',
  color: 'palette',
  audio: 'mic',
  storage: 'hard-drive',
  network: 'wifi',
  advanced: 'sliders',
};

function Group({
  id,
  title,
  subtitle,
  open,
  onToggle,
  children,
}: {
  id: string;
  title: string;
  subtitle: string;
  open: boolean;
  onToggle: () => void;
  children: ReactNode;
}) {
  return (
    <section className="settings-group" data-open={open}>
      <button type="button" className="settings-group__head" onClick={onToggle} aria-expanded={open} aria-controls={`settings-${id}`}>
        <span className="settings-group__icon">
          <Icon name={sectionIcons[id] ?? 'settings'} size={16} />
        </span>
        <span className="stack stack--sm">
          <span className="settings-group__title">{title}</span>
          <span className="tiny faint">{subtitle}</span>
        </span>
        <span className="settings-group__chev">
          <Icon name="chevron-right" size={16} />
        </span>
      </button>
      {open ? (
        <div className="settings-group__body" id={`settings-${id}`}>
          {children}
        </div>
      ) : null}
    </section>
  );
}

export function SettingsScreen({
  settings,
  patchSettings,
  camera,
  broadcaster,
  health,
  galleryBytes,
  galleryCount,
  onClearGallery,
  onResetSettings,
  toast,
}: Props) {
  const [open, setOpen] = useState<string>('camera');
  const [showPassword, setShowPassword] = useState(false);
  const [resetOpen, setResetOpen] = useState(false);
  const [clearOpen, setClearOpen] = useState(false);
  const [quota, setQuota] = useState<{ usage: number; quota: number } | null>(null);
  const [testing, setTesting] = useState(false);
  const [testResult, setTestResult] = useState<string | null>(null);
  const streaming = broadcaster.phase !== 'idle' && broadcaster.phase !== 'error';

  useEffect(() => {
    if (!navigator.storage?.estimate) return;
    void navigator.storage.estimate().then((estimate) => {
      setQuota({ usage: estimate.usage ?? 0, quota: estimate.quota ?? 0 });
    });
  }, [galleryBytes]);

  const maxWidth = camera.capabilities.width?.max ?? 0;
  const maxHeight = camera.capabilities.height?.max ?? 0;
  const maxFps = camera.capabilities.frameRate?.max ?? 0;

  const supportedResolutions = useMemo(
    () =>
      RESOLUTION_PRESETS.map((preset) => ({
        ...preset,
        supported: !maxWidth || !maxHeight ? true : preset.width <= maxWidth && preset.height <= maxHeight,
      })),
    [maxWidth, maxHeight],
  );

  const estimatedBandwidth = Math.round(settings.bitrateKbps * 1.18);
  const actual = camera.snapshot;
  const toggleGroup = (id: string) => setOpen((current) => (current === id ? '' : id));

  const testConnection = async () => {
    setTesting(true);
    setTestResult(null);
    try {
      const response = await fetch('/api/health', { cache: 'no-store' });
      const body = (await response.json()) as ServerHealth;
      setTestResult(
        `Signaling online · v${body.version} · ${body.activeSessions} active session${body.activeSessions === 1 ? '' : 's'} · ${
          body.turnConfigured ? 'TURN relay configured' : 'LAN direct via STUN — TURN optional'
        }`,
      );
    } catch {
      setTestResult('Signaling server unreachable from this device.');
    } finally {
      setTesting(false);
    }
  };

  return (
    <StudioPage
      eyebrow="Control room"
      title="Settings"
      description="Hardware capabilities are detected at runtime. Unsupported controls stay visible but disabled, never simulated."
      actions={<Badge variant={streaming ? 'live' : 'outline'}>{streaming ? 'On air' : 'Standby'}</Badge>}
    >
      {streaming ? (
        <div className="mb-3">
          <Banner tone="info" icon="info">
            You are live. Camera and encoding changes may briefly renegotiate the stream. Distribution settings apply to the next session.
          </Banner>
        </div>
      ) : null}

      <Group id="camera" title="Camera" subtitle="Lens, orientation and viewfinder" open={open === 'camera'} onToggle={() => toggleGroup('camera')}>
        <Field label="Camera lens" hint={`${camera.devices.length} detected`}>
          <select className="select" value={settings.cameraDeviceId ?? ''} onChange={(event) => camera.selectDevice(event.target.value)}>
            <option value="">Automatic ({settings.facing === 'environment' ? 'rear' : 'front'})</option>
            {camera.devices.map((device, index) => (
              <option key={device.deviceId || index} value={device.deviceId}>
                {device.label || `Camera ${index + 1}`}
              </option>
            ))}
          </select>
        </Field>

        <Field label="Default facing">
          <Segmented
            ariaLabel="Default camera facing"
            value={settings.facing}
            onChange={(value) => patchSettings({ cameraDeviceId: null, facing: value })}
            options={[
              { value: 'environment', label: 'Rear' },
              { value: 'user', label: 'Front' },
            ]}
          />
        </Field>

        <SettingRow title="Mirror front preview" sub="Preview only. The outgoing feed is never mirrored.">
          <Toggle checked={settings.mirrorFront} label="Mirror front preview" onChange={(value) => patchSettings({ mirrorFront: value })} />
        </SettingRow>

        <Field label="Composition grid">
          <Segmented<GridMode>
            ariaLabel="Composition grid"
            value={settings.grid}
            onChange={(value) => patchSettings({ grid: value })}
            options={[
              { value: 'off', label: 'Off' },
              { value: 'thirds', label: 'Thirds' },
              { value: 'crosshair', label: 'Crosshair' },
            ]}
          />
        </Field>

        <SettingRow title="Safe-area guides" sub="Title-safe and action-safe borders in the preview only.">
          <Toggle checked={settings.safeArea} label="Safe areas" onChange={(value) => patchSettings({ safeArea: value })} />
        </SettingRow>
        <SettingRow title="Horizontal level" sub="Device motion sensor; may require permission on iOS.">
          <Toggle checked={settings.level} label="Horizontal level" onChange={(value) => patchSettings({ level: value })} />
        </SettingRow>

        <div className="settings-note">
          <strong>Detected:</strong>{' '}
          {actual ? `${actual.width}×${actual.height} @ ${Math.round(actual.frameRate)} fps` : 'Camera starting…'} · torch{' '}
          {camera.torchSupported ? 'available' : 'unavailable'} · optical zoom{' '}
          {camera.zoomSupported ? `${camera.zoomRange.min}–${camera.zoomRange.max}×` : 'not exposed by this browser'}
        </div>
      </Group>

      <Group id="quality" title="Video quality" subtitle="Resolution, frame rate, codec and bitrate" open={open === 'quality'} onToggle={() => toggleGroup('quality')}>
        <Field label="Resolution" hint={maxWidth ? `hardware max ${maxWidth}×${maxHeight}` : 'detecting…'}>
          <div className="preset-grid" style={{ gridTemplateColumns: '1fr 1fr' }}>
            {supportedResolutions.map((preset) => (
              <button
                key={preset.id}
                type="button"
                className="preset-card"
                style={{
                  padding: 12,
                  gap: 4,
                  borderColor: settings.resolutionId === preset.id ? 'rgba(59,130,246,.55)' : undefined,
                  opacity: preset.supported ? 1 : 0.45,
                }}
                disabled={!preset.supported}
                onClick={() => patchSettings({ resolutionId: preset.id })}
              >
                <div className="row row--between">
                  <span className="preset-card__name" style={{ fontSize: 12 }}>{preset.label}</span>
                  {settings.resolutionId === preset.id ? <Icon name="check" size={14} /> : null}
                </div>
                <span className="preset-card__meta">{preset.width}×{preset.height} · {preset.note}</span>
                {!preset.supported ? <span className="tiny" style={{ color: 'var(--warning)' }}>Not supported by this camera</span> : null}
              </button>
            ))}
          </div>
        </Field>

        <Field label="Frame rate" hint={maxFps ? `hardware max ${Math.round(maxFps)} fps` : 'detecting…'}>
          <Segmented
            ariaLabel="Frame rate"
            value={String(settings.fps)}
            onChange={(value) => patchSettings({ fps: Number(value) as AppSettings['fps'] })}
            options={FRAME_RATES.map((fps) => ({
              value: String(fps),
              label: `${fps}`,
              disabled: Boolean(maxFps && maxFps < fps),
            }))}
          />
        </Field>

        <Field label="Target bitrate" hint={`${formatBitrate(settings.bitrateKbps)} · ~${estimatedBandwidth} kbps with overhead`}>
          <input
            className="range"
            type="range"
            min={500}
            max={20000}
            step={250}
            value={settings.bitrateKbps}
            onChange={(event) => patchSettings({ bitrateKbps: Number(event.target.value) })}
            aria-label="Target bitrate"
          />
          <div className="range-labels">
            <span>500 kbps</span>
            <span className="mono">{settings.bitrateKbps} kbps</span>
            <span>20 Mbps</span>
          </div>
        </Field>

        <Field label="Video codec">
          <select
            className="select"
            value={settings.codec}
            onChange={(event) => patchSettings({ codec: event.target.value as CodecPreference })}
          >
            <option value="auto">Automatic (best hardware path)</option>
            <option value="H264">H.264 / AVC — broadest compatibility</option>
            <option value="VP8">VP8 — legacy WebRTC</option>
            <option value="VP9">VP9 — efficient, Chrome/Firefox</option>
            <option value="AV1">AV1 — newest hardware only</option>
          </select>
        </Field>

        <SettingRow title="Adaptive bitrate" sub="WebRTC congestion control is always active; it cannot be disabled by a web page.">
          <span className="chip chip--success">Always on</span>
        </SettingRow>

        <Field label="Priority when constrained">
          <Segmented
            ariaLabel="Degradation preference"
            value={settings.degradation}
            onChange={(value) => patchSettings({ degradation: value })}
            options={[
              { value: 'balanced', label: 'Balanced' },
              { value: 'maintain-resolution', label: 'Quality' },
              { value: 'maintain-framerate', label: 'Stability' },
            ]}
          />
        </Field>
        <div className="settings-note">
          WebRTC congestion control is always active. Browser capture cannot guarantee sustained 4K/60; actual resolution and FPS are
          shown from the live track.
        </div>
      </Group>

      <Group id="streaming" title="Streaming" subtitle="Access, sessions and reconnection" open={open === 'streaming'} onToggle={() => toggleGroup('streaming')}>
        <Field label="Session visibility">
          <Segmented
            ariaLabel="Session visibility"
            value={settings.visibility}
            onChange={(value) => patchSettings({ visibility: value })}
            options={[
              { value: 'public', label: 'Link only' },
              { value: 'private', label: 'Password' },
            ]}
          />
        </Field>

        {settings.visibility === 'private' ? (
          <Field label="Stream password" hint="minimum 6 characters">
            <div className="row">
              <input
                className="input"
                type={showPassword ? 'text' : 'password'}
                value={settings.password}
                autoComplete="new-password"
                onChange={(event) => patchSettings({ password: event.target.value })}
                placeholder="Share separately from the link"
              />
              <button type="button" className="icon-btn icon-btn--plain" aria-label={showPassword ? 'Hide password' : 'Show password'} onClick={() => setShowPassword((value) => !value)}>
                <Icon name={showPassword ? 'eye-off' : 'eye'} size={17} />
              </button>
            </div>
          </Field>
        ) : null}

        <Field label="Maximum receivers" hint="WebRTC mesh: each viewer is one peer connection">
          <input
            className="range"
            type="range"
            min={1}
            max={8}
            step={1}
            value={settings.maxViewers}
            onChange={(event) => patchSettings({ maxViewers: Number(event.target.value) })}
            aria-label="Maximum receivers"
          />
          <div className="range-labels">
            <span>1</span>
            <span className="mono">{settings.maxViewers} viewers</span>
            <span>8</span>
          </div>
        </Field>

        <SettingRow title="Auto-reconnect" sub="Recover the signaling socket after temporary network loss.">
          <Toggle checked={settings.autoReconnect} label="Auto reconnect" onChange={(value) => patchSettings({ autoReconnect: value })} />
        </SettingRow>
        <div className="settings-note">
          <strong>Applies to the next broadcast.</strong> Visibility, password and viewer limit are fixed into the session when you go live.
          Rotate the link to change access mid-session.
        </div>
      </Group>

      <Group id="ndi" title="NDI" subtitle="Native broadcast output" open={open === 'ndi'} onToggle={() => toggleGroup('ndi')}>
        <Banner tone="warning" icon="ndi">
          NDI is not available in the browser build. A browser cannot access the official NDI SDK or advertise a native NDI source. The
          repository includes an Android/iOS adapter that compiles only when the licensed NDI SDK is installed.
        </Banner>
        <div className="setting-row">
          <div className="setting-row__body">
            <div className="setting-row__title">NDI output</div>
            <div className="setting-row__sub">Status: unavailable in this runtime</div>
          </div>
          <span className="chip chip--warning">SDK required</span>
        </div>
        <div className="settings-note">
          Native setup: place the official NDI SDK in <code>android/app/libs/ndi</code> or add the iOS NDI framework, then build the
          <code> ndi </code> flavor. Requires a valid NDI SDK license. Audio follows the same enable toggle as WebRTC.
        </div>
      </Group>

      <Group id="hdmi" title="Clean HDMI" subtitle="External display output" open={open === 'hdmi'} onToggle={() => toggleGroup('hdmi')}>
        <Banner tone="warning" icon="monitor">
          A browser tab cannot produce a clean independent HDMI feed. Native Android uses DisplayManager + Presentation; iOS uses a second
          UIScreen window. Both render the camera track without app chrome.
        </Banner>
        <div className="list">
          <div className="list-row">
            <div className="list-row__body">
              <div className="list-row__title">External display</div>
              <div className="list-row__sub">Detection requires native platform APIs</div>
            </div>
            <span className="chip">Unavailable here</span>
          </div>
          <div className="list-row">
            <div className="list-row__body">
              <div className="list-row__title">USB-C video output</div>
              <div className="list-row__sub">Not all USB-C phones support DisplayPort Alt Mode</div>
            </div>
            <span className="chip chip--warning">Capability gated</span>
          </div>
        </div>
      </Group>

      <Group id="color" title="Color & LOG" subtitle="Profiles, monitoring and LUTs" open={open === 'color'} onToggle={() => toggleGroup('color')}>
        <Field label="Color profile">
          <Segmented
            ariaLabel="Color profile"
            value="standard"
            onChange={() => toast('Native LOG/flat profiles are only available in the Android/iOS app.', 'info')}
            options={[
              { value: 'standard', label: 'Standard / sRGB' },
              { value: 'flat', label: 'Flat', disabled: true },
              { value: 'log', label: 'Native LOG', disabled: true },
            ]}
          />
        </Field>
        <div className="settings-note">
          <strong>No fake LOG.</strong> Browser capture applies the platform ISP color pipeline. Flat/Neutral or native Log requires the
          camera pipeline to expose a genuine profile; the native builds detect that capability and keep it disabled when unavailable.
          Monitoring LUTs never affect the clean output.
        </div>
      </Group>

      <Group id="audio" title="Audio" subtitle="Microphone, processing and levels" open={open === 'audio'} onToggle={() => toggleGroup('audio')}>
        <Field label="Microphone input" hint={`${camera.audioDevices.length} detected`}>
          <select className="select" value={settings.audioDeviceId ?? ''} onChange={(event) => camera.selectAudioDevice(event.target.value)}>
            <option value="">System default</option>
            {camera.audioDevices.map((device, index) => (
              <option key={device.deviceId || index} value={device.deviceId}>
                {device.label || `Microphone ${index + 1}`}
              </option>
            ))}
          </select>
        </Field>

        <SettingRow title="Microphone" sub="Send audio with the camera feed.">
          <Toggle checked={settings.audioEnabled} label="Microphone" onChange={(value) => patchSettings({ audioEnabled: value })} />
        </SettingRow>

        <div className="field">
          <span className="field__label">
            <span>Input level</span>
            <span className="faint tiny">{settings.audioEnabled ? (camera.audioTrack?.enabled ? 'Live' : 'Muted') : 'Disabled'}</span>
          </span>
          <div style={{ height: 10, borderRadius: 5, background: 'var(--bg-soft)', overflow: 'hidden', border: '1px solid var(--border)' }}>
            <div
              style={{
                height: '100%',
                width: `${Math.round(camera.audioLevel * 100)}%`,
                background: camera.audioLevel > 0.9 ? 'var(--danger)' : camera.audioLevel > 0.7 ? 'var(--warning)' : 'linear-gradient(90deg, var(--teal), var(--success))',
                transition: 'width 80ms linear',
              }}
            />
          </div>
        </div>

        <SettingRow title="Noise suppression" sub="Hardware/browser noise reduction when supported.">
          <Toggle checked={settings.noiseSuppression} label="Noise suppression" onChange={(value) => patchSettings({ noiseSuppression: value })} />
        </SettingRow>
        <SettingRow title="Echo cancellation" sub="Recommended when using the phone speaker.">
          <Toggle checked={settings.echoCancellation} label="Echo cancellation" onChange={(value) => patchSettings({ echoCancellation: value })} />
        </SettingRow>
        <SettingRow title="Automatic gain" sub="Normalize quiet microphones.">
          <Toggle checked={settings.autoGainControl} label="Automatic gain control" onChange={(value) => patchSettings({ autoGainControl: value })} />
        </SettingRow>
        <p className="settings-note">
          External microphones appear as browser audio inputs automatically. Exclusive USB audio routing and monitoring are native-only.
        </p>
      </Group>

      <Group id="storage" title="Storage" subtitle="Local captures and browser quota" open={open === 'storage'} onToggle={() => toggleGroup('storage')}>
        <div className="stat-grid">
          <div className="stat">
            <span className="stat__label">Photos</span>
            <span className="stat__value">{galleryCount}</span>
          </div>
          <div className="stat">
            <span className="stat__label">On this device</span>
            <span className="stat__value stat__value--sm">{formatBytes(galleryBytes)}</span>
          </div>
          <div className="stat">
            <span className="stat__label">App storage quota</span>
            <span className="stat__value stat__value--sm">{quota?.quota ? formatBytes(quota.quota) : '—'}</span>
          </div>
          <div className="stat">
            <span className="stat__label">Network uploads</span>
            <span className="stat__value stat__value--sm">None</span>
          </div>
        </div>
        <SettingRow title="Save captures to device" sub="Downloads each photo to this device. Native apps save directly to Photos/MediaStore.">
          <Toggle
            checked={settings.saveCapturesToDevice}
            label="Save captures to device"
            onChange={(value) => patchSettings({ saveCapturesToDevice: value })}
          />
        </SettingRow>
        <SettingRow title="Shutter sound" sub="Generated confirmation; system camera sounds cannot be controlled from the browser.">
          <Toggle checked={settings.shutterSound} label="Shutter sound" onChange={(value) => patchSettings({ shutterSound: value })} />
        </SettingRow>
        <Button variant="destructive" className="w-full" disabled={galleryCount === 0} onClick={() => setClearOpen(true)}>
          <Icon name="trash" size={14} /> Clear local captures
        </Button>
      </Group>

      <Group id="network" title="Network" subtitle="LAN, optional TURN and signaling health" open={open === 'network'} onToggle={() => toggleGroup('network')}>
        <div className="list">
          <div className="list-row">
            <div className="list-row__body">
              <div className="list-row__title">Signaling server</div>
              <div className="list-row__sub">{health ? `${health.status} · v${health.version}` : 'checking…'}</div>
            </div>
            <span className={`chip ${health ? 'chip--success' : 'chip--warning'}`}>{health ? 'Online' : 'Unknown'}</span>
          </div>
          <div className="list-row">
            <div className="list-row__body">
              <div className="list-row__title">TURN relay</div>
              <div className="list-row__sub">{health?.turnConfigured ? 'Configured for client-isolated Wi-Fi' : 'Optional; direct LAN WebRTC is used by default'}</div>
            </div>
            <span className={`chip ${health?.turnConfigured ? 'chip--success' : ''}`}>{health?.turnConfigured ? 'Ready' : 'Optional'}</span>
          </div>
          <div className="list-row">
            <div className="list-row__body">
              <div className="list-row__title">Current path</div>
              <div className="list-row__sub">
                {broadcaster.diagnostics.network} · {broadcaster.diagnostics.rttMs || 0} ms RTT · {broadcaster.diagnostics.jitterMs || 0} ms jitter
              </div>
            </div>
            <span className="chip">{broadcaster.viewers > 0 ? 'WebRTC' : 'Idle'}</span>
          </div>
        </div>
        <Button variant="outline" className="w-full" onClick={() => void testConnection()} disabled={testing}>
          <Icon name={testing ? 'loader' : 'activity'} size={14} className={testing ? 'spin' : ''} /> Run connectivity test
        </Button>
        {testResult ? <div className="settings-note">{testResult}</div> : null}
        <div className="settings-note">
          Normal home/office Wi-Fi uses direct peer-to-peer WebRTC. Add a LAN TURN relay only when the router isolates clients; no domain or external service is needed.
        </div>
      </Group>

      <Group id="advanced" title="Advanced" subtitle="Thermal, diagnostics and reset" open={open === 'advanced'} onToggle={() => toggleGroup('advanced')}>
        <SettingRow title="Thermal-aware encoding" sub="Reduces target bitrate when sustained CPU limiting is detected.">
          <Toggle checked={settings.thermalGuard} label="Thermal guard" onChange={(value) => patchSettings({ thermalGuard: value })} />
        </SettingRow>
        <div className="list">
          <div className="list-row">
            <div className="list-row__body">
              <div className="list-row__title">Protocol</div>
              <div className="list-row__sub">CamLink WebRTC signaling</div>
            </div>
            <span className="chip mono">v{health?.protocolVersion ?? 1}</span>
          </div>
          <div className="list-row">
            <div className="list-row__body">
              <div className="list-row__title">Quality limitation</div>
              <div className="list-row__sub">Reported by the active RTCRtpSender</div>
            </div>
            <span className="chip">{broadcaster.diagnostics.limitation}</span>
          </div>
          <div className="list-row">
            <div className="list-row__body">
              <div className="list-row__title">Join latency</div>
              <div className="list-row__sub">Round-trip time on the selected ICE candidate pair</div>
            </div>
            <span className="chip mono">{broadcaster.diagnostics.rttMs || '—'} ms</span>
          </div>
        </div>
        <Button variant="destructive" className="w-full" onClick={() => setResetOpen(true)}>
          <Icon name="reset" size={14} /> Reset all settings
        </Button>
        <p className="settings-note">
          CamLink never uploads camera footage or photos. Sessions store only hashed credentials and metadata in SQLite on the server.
        </p>
      </Group>

      <Modal open={resetOpen} onClose={() => setResetOpen(false)} title="Reset settings?">
        <p className="muted small">Camera, quality, audio, streaming and viewfinder preferences return to defaults. Saved presets and photos are kept.</p>
        <div className="sheet__actions">
          <Button
            variant="destructive"
            className="w-full"
            onClick={() => {
              onResetSettings();
              setResetOpen(false);
              toast('Settings reset to defaults', 'success');
            }}
          >
            Reset settings
          </Button>
          <Button variant="ghost" className="w-full" onClick={() => setResetOpen(false)}>
            Cancel
          </Button>
        </div>
      </Modal>

      <Modal open={clearOpen} onClose={() => setClearOpen(false)} title="Clear local captures?">
        <p className="muted small">All {galleryCount} locally stored photos will be permanently deleted.</p>
        <div className="sheet__actions">
          <Button
            variant="destructive"
            className="w-full"
            onClick={async () => {
              await onClearGallery();
              setClearOpen(false);
              toast('Local captures cleared', 'info');
            }}
          >
            Delete photos
          </Button>
          <Button variant="ghost" className="w-full" onClick={() => setClearOpen(false)}>
            Cancel
          </Button>
        </div>
      </Modal>

      <p className="mt-5 text-center font-mono text-[8px] uppercase tracking-[0.12em] text-white/25">
        CamLink Studio · browser reference build · {DEFAULT_SETTINGS.resolutionId === settings.resolutionId ? 'defaults active' : 'custom profile'}
      </p>
    </StudioPage>
  );
}
