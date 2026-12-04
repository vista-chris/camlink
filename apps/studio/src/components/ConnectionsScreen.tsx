import { useEffect, useMemo, useState } from 'react';
import QRCode from 'qrcode';
import {
  AlertTriangle,
  Check,
  Clock3,
  Copy,
  ExternalLink,
  Link2,
  Monitor,
  Pause,
  Play,
  QrCode,
  Radio,
  RadioTower,
  RefreshCw,
  ShieldCheck,
  Square,
  Users,
  Wifi,
  WifiOff,
} from 'lucide-react';
import type { UseBroadcasterResult } from '../hooks/useBroadcaster.ts';
import type { UseCameraResult } from '../hooks/useCamera.ts';
import type { AppSettings } from '../lib/settings.ts';
import { formatBitrate, formatDuration, formatTimeLeft } from '../lib/format.ts';
import { Alert, AlertDescription, AlertTitle } from './ui/alert.tsx';
import { Badge } from './ui/badge.tsx';
import { Button } from './ui/button.tsx';
import { Input } from './ui/input.tsx';
import { Separator } from './ui/separator.tsx';
import { Modal } from './ui.tsx';
import { LiveBadge, MetricTile, Panel, SectionLabel, StudioPage } from './StudioChrome.tsx';
import type { ToastTone } from '../hooks/useToast.ts';

interface Props {
  broadcaster: UseBroadcasterResult;
  camera: UseCameraResult;
  settings: AppSettings;
  onStart: () => Promise<void>;
  onOpenStudio: () => void;
  toast: (message: string, tone?: ToastTone) => void;
}

function withReceiverParams(url: string, audio = true, clean = true, password?: string | null): string {
  try {
    const next = new URL(url);
    if (clean) next.searchParams.set('clean', '1');
    next.searchParams.set('audio', audio ? '1' : '0');
    next.searchParams.set('fit', 'contain');
    if (password) next.hash = `p=${encodeURIComponent(password)}`;
    return next.toString();
  } catch {
    return url;
  }
}

function CopyControl({ value, label, onCopied }: { value: string; label: string; onCopied: (ok: boolean) => void }) {
  const [copied, setCopied] = useState(false);
  const copy = async () => {
    try {
      await navigator.clipboard.writeText(value);
      setCopied(true);
      onCopied(true);
      window.setTimeout(() => setCopied(false), 1600);
    } catch {
      onCopied(false);
    }
  };
  return (
    <Button type="button" variant="secondary" size="sm" onClick={() => void copy()}>
      {copied ? <Check /> : <Copy />}
      {copied ? 'Copied' : label}
    </Button>
  );
}

export function ConnectionsScreen({ broadcaster, camera, settings, onStart, onOpenStudio, toast }: Props) {
  const [qr, setQr] = useState<string | null>(null);
  const [confirm, setConfirm] = useState<'rotate' | 'stop' | null>(null);
  const [busy, setBusy] = useState(false);
  const session = broadcaster.session;
  const live = broadcaster.phase === 'live' || broadcaster.phase === 'paused' || broadcaster.phase === 'reconnecting';
  const obsUrl = useMemo(
    () => (session ? withReceiverParams(session.viewerUrl, true, true, broadcaster.sessionPassword) : ''),
    [session, broadcaster.sessionPassword],
  );
  const turnConfigured = Boolean(
    session?.iceServers.some((server) => {
      const urls = Array.isArray(server.urls) ? server.urls : [server.urls];
      return urls.some((url) => url.startsWith('turn:') || url.startsWith('turns:'));
    }),
  );

  useEffect(() => {
    let cancelled = false;
    if (!session) {
      setQr(null);
      return;
    }
    QRCode.toDataURL(withReceiverParams(session.viewerUrl, true, false), {
      margin: 1,
      width: 512,
      errorCorrectionLevel: 'M',
      color: { dark: '#080a0c', light: '#ffffff' },
    })
      .then((value) => {
        if (!cancelled) setQr(value);
      })
      .catch(() => setQr(null));
    return () => {
      cancelled = true;
    };
  }, [session]);

  const start = async () => {
    setBusy(true);
    try {
      await onStart();
    } finally {
      setBusy(false);
    }
  };

  const rotate = async () => {
    setConfirm(null);
    setBusy(true);
    await broadcaster.rotateLink();
    setBusy(false);
    toast('Viewer link rotated. Previous links are now invalid.', 'success');
  };

  const stop = async () => {
    setConfirm(null);
    setBusy(true);
    await broadcaster.stop();
    setBusy(false);
    toast('Broadcast ended and session revoked.', 'success');
  };

  return (
    <StudioPage
      eyebrow="Distribution"
      title={session ? 'Broadcast link' : 'Connections'}
      description="LAN-only WebRTC Browser Source for OBS, vMix, Wirecast, Streamlabs, XSplit and Ecamm. No domain or cloud account."
      actions={
        <>
          <LiveBadge live={live} label={live ? 'On air' : session ? 'Session ready' : 'Standby'} />
          {session ? (
            <Button variant="camera" size="sm" onClick={onOpenStudio}>
              <Radio /> Viewfinder
            </Button>
          ) : null}
        </>
      }
    >
      {!session ? (
        <div className="flex flex-col gap-4">
          {camera.status === 'error' ? (
            <Alert variant="destructive">
              <AlertTriangle />
              <AlertTitle>Camera unavailable</AlertTitle>
              <AlertDescription className="flex flex-col items-start gap-2">
                {camera.error ?? 'Allow camera access before starting a broadcast.'}
                <Button variant="outline" size="sm" onClick={onOpenStudio}>
                  <Radio /> Open viewfinder
                </Button>
              </AlertDescription>
            </Alert>
          ) : null}

          <Panel title="No active broadcast" eyebrow="Transport" action={<Badge variant="outline">Idle</Badge>}>
            <div className="flex flex-col gap-4">
              <div className="grid grid-cols-2 gap-2 lg:grid-cols-4">
                <MetricTile label="Camera" value={camera.status === 'ready' ? 'Ready' : camera.status} tone={camera.status === 'ready' ? 'success' : 'danger'} />
                <MetricTile label="Quality" value={`${settings.resolutionId} · ${settings.fps} fps`} />
                <MetricTile label="Target bitrate" value={formatBitrate(settings.bitrateKbps)} />
                <MetricTile label="Audio" value={settings.audioEnabled ? 'Enabled' : 'Off'} />
              </div>
              <Separator className="bg-white/8" />
              <div className="flex flex-col items-start justify-between gap-3 sm:flex-row sm:items-center">
                <p className="max-w-xl text-xs leading-relaxed text-muted-foreground">
                  Go live to generate an unguessable Browser Source URL. The phone and OBS must be on the same Wi-Fi;
                  the receiver URL uses your computer's LAN address.
                </p>
                <Button size="lg" onClick={() => void start()} disabled={busy || camera.status !== 'ready'}>
                  <Radio /> {busy ? 'Creating session…' : 'Start broadcast'}
                </Button>
              </div>
            </div>
          </Panel>

          <div className="grid gap-4 lg:grid-cols-2">
            <Panel title="How it works" eyebrow="Workflow">
              <ol className="pro-steps">
                <li>Start the broadcast. CamLink creates a fresh session with a cryptographically random bearer token.</li>
                <li>Copy the Browser Source URL into OBS, or scan the QR on another device.</li>
                <li>The receiver negotiates WebRTC directly over Wi-Fi. TURN is only needed on client-isolated networks.</li>
                <li>Keep the studio open while broadcasting. The clean receiver has no app UI or overlays.</li>
              </ol>
            </Panel>
            <Panel title="Outputs" eyebrow="Routing">
              <div className="pro-output-rows">
                <div><Link2 /><span>Browser Source</span><Badge variant="outline">Ready to start</Badge></div>
                <div><RadioTower /><span>NDI</span><Badge variant="outline">Native SDK</Badge></div>
                <div><Monitor /><span>Clean HDMI</span><Badge variant="outline">Native display</Badge></div>
              </div>
            </Panel>
          </div>
        </div>
      ) : (
        <div className="grid gap-4 xl:grid-cols-[minmax(0,1fr)_316px]">
          <div className="flex min-w-0 flex-col gap-4">
            <Panel
              eyebrow="Browser Source"
              title={live ? 'Camera is live' : broadcaster.phase === 'error' ? 'Connection lost' : 'Starting session'}
              action={<Badge variant={live ? 'live' : 'warning'}>{live ? 'On air' : broadcaster.phase}</Badge>}
            >
              <div className="flex flex-col gap-3">
                <div className="flex flex-col gap-2 sm:flex-row">
                  <Input value={session.viewerUrl} readOnly aria-label="Viewer URL" className="font-mono text-[11px]" onFocus={(event) => event.target.select()} />
                  <div className="flex gap-2">
                    <CopyControl value={session.viewerUrl} label="Copy URL" onCopied={(ok) => toast(ok ? 'Viewer URL copied' : 'Copy failed', ok ? 'success' : 'error')} />
                    <CopyControl value={obsUrl} label="Copy for OBS" onCopied={(ok) => toast(ok ? 'OBS URL copied with clean mode' : 'Copy failed', ok ? 'success' : 'error')} />
                  </div>
                </div>
                <div className="flex flex-wrap items-center gap-2">
                  <Button variant="camera" size="sm" onClick={() => window.open(session.viewerUrl, '_blank', 'noopener,noreferrer')}>
                    <ExternalLink /> Open receiver
                  </Button>
                  <Badge variant="outline"><ShieldCheck /> Token protected</Badge>
                  {session.session.hasPassword ? <Badge variant="warning">Password protected</Badge> : null}
                  <span className="text-[10px] text-muted-foreground">
                    LAN origin <span className="font-mono text-white/70">{window.location.origin}</span>
                  </span>
                </div>
                <p className="pro-hint">
                  OBS and the phone must be on the same Wi-Fi. If OBS is on another device, open the studio through the
                  computer's LAN address before copying. The link carries a secret token—treat it like a broadcast key.
                </p>
              </div>
            </Panel>

            <div className="grid grid-cols-2 gap-2 lg:grid-cols-4">
              <MetricTile label="Viewers" value={broadcaster.viewers} unit={`/ ${session.session.maxViewers}`} tone="accent" />
              <MetricTile label="Duration" value={formatDuration(broadcaster.elapsedSeconds)} />
              <MetricTile label="Bitrate" value={broadcaster.diagnostics.bitrateKbps || 0} unit="kbps" />
              <MetricTile label="RTT" value={broadcaster.diagnostics.rttMs || '—'} unit="ms" />
            </div>

            {broadcaster.error ? (
              <Alert variant="destructive">
                <AlertTriangle />
                <AlertTitle>Transport issue</AlertTitle>
                <AlertDescription className="flex flex-col items-start gap-1">
                  {broadcaster.error}
                  <Button variant="outline" size="sm" onClick={broadcaster.retry}>Reconnect</Button>
                </AlertDescription>
              </Alert>
            ) : null}

            <Panel title="OBS Browser Source" eyebrow="Setup" action={<Badge variant="outline">Recommended</Badge>}>
              <ol className="pro-steps">
                <li>In OBS, add a new <strong>Browser</strong> source.</li>
                <li>Paste the copied URL. Set width <strong>1920</strong> and height <strong>1080</strong> for 16:9.</li>
                <li>Disable “Shutdown source when not visible” so reconnection can complete.</li>
                <li>Use the receiver settings gear to choose aspect ratio, fit mode and transparent background.</li>
              </ol>
              <Separator className="my-3 bg-white/8" />
              <div className="flex flex-wrap items-center justify-between gap-2">
                <span className="text-[10px] text-muted-foreground">OBS URL includes clean UI, audio and contain-fit.</span>
                <Badge variant={broadcaster.diagnostics.quality === 'poor' ? 'destructive' : 'success'}>{broadcaster.diagnostics.quality} link</Badge>
              </div>
            </Panel>

            <div className="grid gap-4 lg:grid-cols-2">
              <Panel title="Connection diagnostics" eyebrow="Telemetry">
                <div className="pro-diagnostic-list">
                  <div><span>Signaling</span><Badge variant={broadcaster.phase === 'live' || broadcaster.phase === 'paused' ? 'success' : 'warning'}>{broadcaster.phase}</Badge></div>
                  <div><span>WebRTC path</span><Badge variant={broadcaster.viewers > 0 ? 'success' : 'outline'}>{broadcaster.viewers > 0 ? 'Active' : 'Waiting'}</Badge></div>
                  <div><span>Network</span><span className="font-mono text-[10px] text-white/60">{broadcaster.diagnostics.network}</span></div>
                  <div><span>Limitation</span><span className="font-mono text-[10px] text-white/60">{broadcaster.diagnostics.limitation}</span></div>
                  <div><span>Jitter</span><span className="font-mono text-[10px] text-white/60">{broadcaster.diagnostics.jitterMs || 0} ms</span></div>
                  <div><span>Audio</span><span className="font-mono text-[10px] text-white/60">{settings.audioEnabled ? `${broadcaster.diagnostics.audioBitrateKbps || 0} kbps` : 'Disabled'}</span></div>
                </div>
              </Panel>

              <Panel title="Connection modes" eyebrow="Network">
                <div className="pro-diagnostic-list">
                  <div><span>Local Wi-Fi</span><Badge variant="success">Ready</Badge></div>
                  <div><span>Remote access</span><Badge variant={turnConfigured ? 'warning' : 'outline'}>{turnConfigured ? 'TURN' : 'Optional'}</Badge></div>
                  <div><span>USB tethering</span><span className="text-[10px] text-white/60">Network only</span></div>
                  <div><span>NDI / clean HDMI</span><span className="text-[10px] text-white/60">Native outputs</span></div>
                </div>
                <p className="pro-hint">Normal same-Wi-Fi sessions are direct peer-to-peer. TURN is optional and only needed when the router isolates clients.</p>
              </Panel>
            </div>
          </div>

          <aside className="flex min-w-0 flex-col gap-4">
            <div className="pro-qr">
              <span className="pro-eyebrow">Scan to receive</span>
              {qr ? <img src={qr} alt="QR code for the receiver URL" /> : <QrCode className="size-10 text-black/30" />}
              <p>{session.session.displayName}</p>
            </div>

            <Panel title="Session actions" eyebrow="Control">
              <div className="flex flex-col gap-2">
                <Button variant="outline" className="w-full justify-start text-white" disabled={broadcaster.phase !== 'live'} onClick={() => void broadcaster.pause().then(() => toast('Stream paused', 'info'))}>
                  <Pause /> Pause
                </Button>
                <Button variant="outline" className="w-full justify-start text-white" disabled={broadcaster.phase !== 'paused'} onClick={() => void broadcaster.resume().then(() => toast('Stream resumed', 'success'))}>
                  <Play /> Resume
                </Button>
                <Button variant="outline" className="w-full justify-start text-white" disabled={busy} onClick={() => setConfirm('rotate')}>
                  <RefreshCw /> Rotate link
                </Button>
                <Button variant="destructive" className="w-full justify-start" disabled={busy} onClick={() => setConfirm('stop')}>
                  <Square /> End broadcast
                </Button>
                <Button variant="ghost" className="w-full justify-start text-white" onClick={onOpenStudio}>
                  <Radio /> Back to viewfinder
                </Button>
              </div>
            </Panel>

            <Panel title="Outputs" eyebrow="Routing">
              <div className="pro-output-rows">
                <div><Link2 /><span>Browser Source</span><Badge variant={live ? 'success' : 'outline'}>{live ? 'Ready' : 'Idle'}</Badge></div>
                <div><RadioTower /><span>NDI</span><Badge variant="outline">Native</Badge></div>
                <div><Monitor /><span>Clean HDMI</span><Badge variant="outline">Native</Badge></div>
              </div>
            </Panel>

            <div className="pro-session-facts">
              <div><Clock3 /><span>Expires</span><strong>{formatTimeLeft(session.session.expiresAt)}</strong></div>
              <div><Users /><span>Receiver limit</span><strong>{session.session.maxViewers}</strong></div>
              <div><Wifi /><span>Signaling</span><strong>{broadcaster.phase}</strong></div>
              <div><WifiOff /><span>Cloud</span><strong>Not used</strong></div>
            </div>
          </aside>
        </div>
      )}

      <Modal open={confirm === 'rotate'} onClose={() => setConfirm(null)} title="Rotate viewer link?">
        <p className="muted small">A new secret link is generated immediately. Every connected receiver is disconnected and the old link stops working.</p>
        <div className="sheet__actions">
          <Button className="w-full" onClick={() => void rotate()}>Rotate link and disconnect viewers</Button>
          <Button variant="ghost" className="w-full" onClick={() => setConfirm(null)}>Cancel</Button>
        </div>
      </Modal>

      <Modal open={confirm === 'stop'} onClose={() => setConfirm(null)} title="End broadcast?">
        <p className="muted small">The stream stops, the session is revoked, and every receiver is disconnected.</p>
        <div className="sheet__actions">
          <Button variant="destructive" className="w-full" onClick={() => void stop()}>End broadcast</Button>
          <Button variant="ghost" className="w-full" onClick={() => setConfirm(null)}>Keep streaming</Button>
        </div>
      </Modal>
    </StudioPage>
  );
}
