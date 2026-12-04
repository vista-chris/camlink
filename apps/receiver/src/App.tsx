import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useReceiver } from './hooks/useReceiver.ts';
import { Icon } from './components/Icons.tsx';

type Aspect = 'source' | '16:9' | '9:16' | '1:1' | '4:3';
type Fit = 'contain' | 'cover';
type Background = 'black' | 'transparent';

interface ReceiverParams {
  sessionId: string;
  token: string;
  initialPassword: string;
  clean: boolean;
  audio: boolean;
  aspect: Aspect;
  fit: Fit;
  background: Background;
  stats: boolean;
}

const ASPECT_RATIOS: Record<Exclude<Aspect, 'source'>, number> = {
  '16:9': 16 / 9,
  '9:16': 9 / 16,
  '1:1': 1,
  '4:3': 4 / 3,
};

function parseParams(): ReceiverParams {
  const parts = window.location.pathname.split('/').filter(Boolean);
  const sessionId = parts[0] === 'r' ? (parts[1] ?? '') : (parts[0] ?? '');
  const query = new URLSearchParams(window.location.search);
  const hash = new URLSearchParams(window.location.hash.replace(/^#/, ''));
  const aspectRaw = query.get('aspect') ?? 'source';
  const aspect: Aspect = ['16:9', '9:16', '1:1', '4:3'].includes(aspectRaw) ? (aspectRaw as Aspect) : 'source';
  const fit: Fit = query.get('fit') === 'cover' ? 'cover' : 'contain';
  const background: Background = query.get('bg') === 'transparent' ? 'transparent' : 'black';
  const clean = query.get('ui') === '1' ? false : query.get('clean') === '1';
  const audio = query.has('audio') ? query.get('audio') !== '0' : true;
  const stats = query.get('stats') === '1';
  return {
    sessionId,
    token: query.get('token') ?? '',
    initialPassword: query.get('password') ?? hash.get('p') ?? hash.get('password') ?? '',
    clean,
    audio,
    aspect,
    fit,
    background,
    stats,
  };
}

export default function App() {
  const params = useMemo(parseParams, []);
  const receiver = useReceiver({
    sessionId: params.sessionId,
    token: params.token,
    initialPassword: params.initialPassword,
  });
  const videoRef = useRef<HTMLVideoElement | null>(null);
  const hideTimer = useRef<number | null>(null);
  const [audioEnabled, setAudioEnabled] = useState(params.audio);
  const [audioBlocked, setAudioBlocked] = useState(false);
  const [clean, setClean] = useState(params.clean);
  const [uiVisible, setUiVisible] = useState(!params.clean);
  const [settingsOpen, setSettingsOpen] = useState(false);
  const [statsOpen, setStatsOpen] = useState(params.stats);
  const [aspect, setAspect] = useState<Aspect>(params.aspect);
  const [fit, setFit] = useState<Fit>(params.fit);
  const [background, setBackground] = useState<Background>(params.background);
  const [mirror, setMirror] = useState(false);
  const [password, setPassword] = useState(params.initialPassword);
  const [showPassword, setShowPassword] = useState(false);
  const [copied, setCopied] = useState(false);

  const live = receiver.status === 'live';
  const showChrome = !clean && (uiVisible || settingsOpen);

  useEffect(() => {
    document.body.classList.toggle('receiver-transparent', background === 'transparent');
    return () => document.body.classList.remove('receiver-transparent');
  }, [background]);

  useEffect(() => {
    const video = videoRef.current;
    if (!video) return;
    const stream = receiver.stream;
    if (!stream) return;
    if (video.srcObject !== stream) video.srcObject = stream;
    video.muted = !audioEnabled;
    const attempt = () => {
      video
        .play()
        .then(() => setAudioBlocked(false))
        .catch(() => {
          video.muted = true;
          setAudioBlocked(audioEnabled);
          void video.play().catch(() => undefined);
        });
    };
    attempt();
    const onVolume = () => {
      video.muted = !audioEnabled;
      if (audioEnabled) {
        video
          .play()
          .then(() => setAudioBlocked(false))
          .catch(() => setAudioBlocked(true));
      }
    };
    onVolume();
  }, [receiver.stream, audioEnabled]);

  useEffect(() => {
    if (!live && receiver.status !== 'reconnecting') setUiVisible(true);
  }, [live, receiver.status]);

  useEffect(() => {
    const onMove = () => {
      setUiVisible(true);
      if (hideTimer.current) window.clearTimeout(hideTimer.current);
      if (clean) return;
      hideTimer.current = window.setTimeout(() => setUiVisible(false), 3200);
    };
    window.addEventListener('mousemove', onMove);
    window.addEventListener('touchstart', onMove, { passive: true });
    onMove();
    return () => {
      window.removeEventListener('mousemove', onMove);
      window.removeEventListener('touchstart', onMove);
      if (hideTimer.current) window.clearTimeout(hideTimer.current);
    };
  }, [clean]);

  const toggleAudio = useCallback(() => {
    setAudioEnabled((current) => {
      const next = !current;
      setAudioBlocked(false);
      try {
        localStorage.setItem('camlink.receiver.audio', next ? '1' : '0');
      } catch {
        // Ignore storage denial.
      }
      return next;
    });
  }, []);

  const toggleFullscreen = useCallback(() => {
    if (!document.fullscreenElement) {
      void document.documentElement.requestFullscreen?.().catch(() => undefined);
    } else {
      void document.exitFullscreen?.().catch(() => undefined);
    }
  }, []);

  const enableAudio = useCallback(() => {
    setAudioEnabled(true);
    setAudioBlocked(false);
    const video = videoRef.current;
    if (video) {
      video.muted = false;
      void video.play().catch(() => setAudioBlocked(true));
    }
  }, []);

  const toggleClean = useCallback(() => {
    setClean((current) => !current);
    setSettingsOpen(false);
  }, []);

  const copyUrl = async () => {
    try {
      await navigator.clipboard.writeText(window.location.href);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1600);
    } catch {
      setCopied(false);
    }
  };

  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if (event.target instanceof HTMLInputElement) return;
      if (event.key === 'm') toggleAudio();
      if (event.key === 'f') toggleFullscreen();
      if (event.key === 's') setStatsOpen((value) => !value);
      if (event.key === 'h') toggleClean();
      if (event.key === 'Escape') {
        setSettingsOpen(false);
        document.exitFullscreen?.().catch(() => undefined);
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [toggleAudio, toggleFullscreen, toggleClean]);

  const frameStyle = useMemo(() => {
    if (aspect === 'source') return { width: '100%', height: '100%' };
    const ratio = ASPECT_RATIOS[aspect];
    return {
      width: `min(100vw, calc(100vh * ${ratio}))`,
      height: `min(100vh, calc(100vw * ${1 / ratio}))`,
    };
  }, [aspect]);

  const showStateOverlay =
    receiver.passwordRequired ||
    receiver.status === 'joining' ||
    receiver.status === 'waiting' ||
    receiver.status === 'reconnecting' ||
    receiver.status === 'error' ||
    receiver.status === 'revoked';

  return (
    <main className={`receiver ${background === 'transparent' ? 'receiver--transparent' : ''}`}>
      <div className="receiver__stage">
        <div
          className={`receiver__frame ${aspect !== 'source' ? 'receiver__frame--letterbox' : ''}`}
          style={frameStyle}
          data-fit={fit}
          data-mirror={mirror}
        >
          <video ref={videoRef} autoPlay playsInline muted={!audioEnabled} aria-label="Live camera feed" />
        </div>

        {live || receiver.status === 'connecting' ? (
          <div className="receiver-chrome" data-visible={showChrome}>
            <div className="receiver-top">
              <div className="receiver-brand">
                <span className="receiver-brand__dot" style={{ background: live ? 'var(--danger)' : 'var(--warning)' }} />
                <div className="stack" style={{ minWidth: 0 }}>
                  <span className="receiver-brand__name">{receiver.session?.displayName ?? 'CamLink'}</span>
                  <span className="receiver-brand__meta">
                    {live ? 'LIVE' : receiver.status.toUpperCase()} · {receiver.viewerCount} viewer{receiver.viewerCount === 1 ? '' : 's'}
                  </span>
                </div>
              </div>
              <div className="receiver-spacer" />
              {receiver.broadcastState?.paused ? <span className="receiver-pill">Paused</span> : null}
              <span className="receiver-pill receiver-pill--live receiver-pill--hide-mobile">
                <span className="receiver-brand__dot" style={{ width: 5, height: 5, flexBasis: 5 }} /> REC
              </span>
              <button
                type="button"
                className="receiver-icon-btn"
                data-active={statsOpen}
                aria-label="Toggle statistics"
                onClick={() => setStatsOpen((value) => !value)}
              >
                <Icon name="stats" size={16} />
              </button>
              <button
                type="button"
                className="receiver-icon-btn"
                aria-label="Receiver settings"
                data-active={settingsOpen}
                onClick={() => setSettingsOpen((value) => !value)}
              >
                <Icon name="settings" size={16} />
              </button>
            </div>

            <div className="receiver-bottom">
              <span className="receiver-pill">
                <Icon name="monitor" size={12} />
                {receiver.stats.width ? `${receiver.stats.width}×${receiver.stats.height}` : '—'} · {receiver.stats.fps || '—'} fps
              </span>
              <span className="receiver-spacer" />
              <div className="receiver-bottom-group">
                <button type="button" className="receiver-icon-btn" data-active={audioEnabled} aria-label={audioEnabled ? 'Mute audio' : 'Enable audio'} onClick={toggleAudio}>
                  <Icon name={audioEnabled ? 'volume' : 'volume-x'} size={16} />
                </button>
                <button type="button" className="receiver-icon-btn" aria-label="Fullscreen" onClick={toggleFullscreen}>
                  <Icon name="fullscreen" size={16} />
                </button>
                <button type="button" className="receiver-icon-btn" aria-label="Hide controls" onClick={toggleClean}>
                  <Icon name="eye" size={16} />
                </button>
              </div>
            </div>
          </div>
        ) : null}

        {statsOpen && live ? (
          <div className="receiver-stats">
            <div>BITRATE <strong>{receiver.stats.bitrateKbps} kbps</strong></div>
            <div>FPS <strong>{receiver.stats.fps}</strong> · RTT <strong>{receiver.stats.rttMs} ms</strong></div>
            <div>LOST <strong>{receiver.stats.packetsLost}</strong> · JITTER <strong>{receiver.stats.jitterMs} ms</strong></div>
            <div>CODEC <strong>{receiver.stats.codec}</strong> · <strong>{receiver.stats.quality}</strong></div>
            <div>AUDIO <strong>{receiver.stats.audioBitrateKbps} kbps</strong></div>
          </div>
        ) : null}

        {audioBlocked && live && !clean ? (
          <button type="button" className="receiver-badge" onClick={enableAudio}>
            <Icon name="volume" size={14} /> Click to enable audio
          </button>
        ) : null}

        {showStateOverlay ? (
          <div className={`receiver-overlay ${background === 'transparent' ? 'receiver-overlay--transparent' : ''}`}>
            {receiver.passwordRequired ? (
              <form
                className="receiver-card"
                onSubmit={(event) => {
                  event.preventDefault();
                  if (password.trim()) receiver.submitPassword(password.trim());
                }}
              >
                <div className="receiver-card__icon">
                  <Icon name="lock" size={24} />
                </div>
                <h1>Password protected</h1>
                <p>This camera is private. Enter the password shared by the broadcaster.</p>
                <div style={{ position: 'relative' }}>
                  <input
                    className="receiver-input"
                    type={showPassword ? 'text' : 'password'}
                    value={password}
                    autoFocus
                    autoComplete="current-password"
                    placeholder="Stream password"
                    onChange={(event) => setPassword(event.target.value)}
                    style={{ paddingRight: 42 }}
                  />
                  <button
                    type="button"
                    onClick={() => setShowPassword((value) => !value)}
                    aria-label={showPassword ? 'Hide password' : 'Show password'}
                    style={{ position: 'absolute', right: 8, top: 8, width: 30, height: 30, color: 'var(--text-3)' }}
                  >
                    <Icon name="eye" size={16} />
                  </button>
                </div>
                {receiver.error ? <div className="receiver-error">{receiver.error}</div> : null}
                <button type="submit" className="receiver-button" disabled={!password.trim()}>
                  <Icon name="lock" size={15} /> Unlock stream
                </button>
                <p className="receiver-hint">For OBS, add the password to the end of the receiver URL as <code>#p=yourpassword</code>. It stays in the browser fragment and is not sent to the server.</p>
              </form>
            ) : (
              <div className="receiver-card">
                <div className={`receiver-card__icon ${receiver.status === 'error' || receiver.status === 'revoked' ? 'receiver-card__icon--danger' : ''}`}>
                  {receiver.status === 'joining' || receiver.status === 'waiting' || receiver.status === 'reconnecting' ? (
                    <div className="receiver-spinner" />
                  ) : (
                    <Icon name={receiver.status === 'revoked' ? 'lock' : 'warning'} size={24} />
                  )}
                </div>
                <h1>
                  {receiver.status === 'joining'
                    ? 'Connecting to camera'
                    : receiver.status === 'waiting'
                      ? 'Waiting for camera'
                      : receiver.status === 'reconnecting'
                        ? 'Reconnecting'
                        : receiver.status === 'revoked'
                          ? 'Broadcast ended'
                          : 'Unable to receive'}
                </h1>
                <p>
                  {receiver.error ??
                    (receiver.status === 'waiting'
                      ? 'The session is valid. The phone has not connected its stream yet.'
                      : 'Establishing a secure WebRTC connection. This page retries automatically.')}
                </p>
                {receiver.status === 'error' || receiver.status === 'revoked' ? (
                  <button type="button" className="receiver-button" onClick={receiver.retry}>
                    <Icon name="refresh" size={15} /> Try again
                  </button>
                ) : (
                  <div className="receiver-hint">Keep this page open. No login or app install is required.</div>
                )}
              </div>
            )}
          </div>
        ) : null}

        {settingsOpen ? (
          <aside className="receiver-panel" aria-label="Receiver settings">
            <div className="receiver-panel__head">
              <h2>Receiver settings</h2>
              <button type="button" className="receiver-icon-btn" style={{ width: 30, height: 30, flexBasis: 30 }} aria-label="Close settings" onClick={() => setSettingsOpen(false)}>
                <Icon name="x" size={14} />
              </button>
            </div>

            <div className="receiver-field">
              <span className="receiver-field__label">Aspect ratio</span>
              <div className="receiver-seg">
                {(['source', '16:9', '9:16', '1:1'] as Aspect[]).map((value) => (
                  <button key={value} type="button" data-active={aspect === value} onClick={() => setAspect(value)}>
                    {value === 'source' ? 'Source' : value}
                  </button>
                ))}
              </div>
            </div>

            <div className="receiver-field">
              <span className="receiver-field__label">Fit</span>
              <div className="receiver-seg">
                <button type="button" data-active={fit === 'contain'} onClick={() => setFit('contain')}>Contain</button>
                <button type="button" data-active={fit === 'cover'} onClick={() => setFit('cover')}>Cover</button>
              </div>
            </div>

            <div className="receiver-field">
              <span className="receiver-field__label">Background</span>
              <div className="receiver-seg">
                <button type="button" data-active={background === 'black'} onClick={() => setBackground('black')}>Black</button>
                <button type="button" data-active={background === 'transparent'} onClick={() => setBackground('transparent')}>Transparent</button>
              </div>
            </div>

            <button type="button" className="receiver-toggle" onClick={() => setMirror((value) => !value)}>
              Mirror preview
              <span className="receiver-switch" data-on={mirror} />
            </button>
            <button type="button" className="receiver-toggle" onClick={() => setStatsOpen((value) => !value)}>
              Show statistics
              <span className="receiver-switch" data-on={statsOpen} />
            </button>
            <button type="button" className="receiver-toggle" onClick={toggleAudio}>
              Audio output
              <span className="receiver-switch" data-on={audioEnabled} />
            </button>

            <div style={{ height: 8 }} />
            <button type="button" className="receiver-button receiver-button--ghost" onClick={() => void copyUrl()}>
              <Icon name={copied ? 'check' : 'link'} size={14} /> {copied ? 'Copied receiver URL' : 'Copy receiver URL'}
            </button>
            <div style={{ height: 6 }} />
            <button type="button" className="receiver-button receiver-button--ghost" onClick={toggleClean}>
              <Icon name="eye" size={14} /> Hide all controls
            </button>

            <p className="receiver-hint" style={{ marginTop: 12 }}>
              Clean mode removes every overlay for broadcast. Press <strong>H</strong> to show controls again, <strong>S</strong> for
              stats, <strong>M</strong> to mute and <strong>F</strong> for fullscreen.
            </p>
            <p className="receiver-hint">
              OBS tip: use a Browser Source at 1920×1080 with “Shutdown source when not visible” disabled. For a transparent
              background, set Background to Transparent and add <code>?bg=transparent&amp;clean=1</code>.
            </p>
          </aside>
        ) : null}
      </div>
    </main>
  );
}
