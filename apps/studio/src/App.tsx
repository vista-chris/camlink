import { useCallback, useEffect, useRef, useState } from 'react';
import { BottomNav, type Tab } from './components/BottomNav.tsx';
import { CameraScreen } from './components/CameraScreen.tsx';
import { ConnectionsScreen } from './components/ConnectionsScreen.tsx';
import { GalleryScreen } from './components/GalleryScreen.tsx';
import { PresetsScreen } from './components/PresetsScreen.tsx';
import { SettingsScreen, type ServerHealth } from './components/SettingsScreen.tsx';
import { ToastStack } from './components/ui.tsx';
import { TooltipProvider } from './components/ui/tooltip.tsx';
import { useBattery } from './hooks/useBattery.ts';
import { useBroadcaster } from './hooks/useBroadcaster.ts';
import { useCamera } from './hooks/useCamera.ts';
import { useToast } from './hooks/useToast.ts';
import { capturePhoto, clearPhotos, downloadBlob, listPhotos, savePhoto, type CapturedPhoto } from './lib/gallery.ts';
import {
  DEFAULT_SETTINGS,
  loadPresets,
  loadSettings,
  savePresets,
  saveSettings,
  type AppSettings,
  type CameraPreset,
} from './lib/settings.ts';

const TAB_HASH: Record<string, Tab> = {
  camera: 'camera',
  connections: 'connections',
  presets: 'presets',
  gallery: 'gallery',
  settings: 'settings',
};

function tabFromHash(): Tab {
  return TAB_HASH[window.location.hash.replace('#', '')] ?? 'camera';
}

function shutterTone(): void {
  try {
    const AudioContextClass =
      window.AudioContext ?? (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
    if (!AudioContextClass) return;
    const context = new AudioContextClass();
    const now = context.currentTime;
    for (const [offset, frequency] of [
      [0, 1750],
      [0.055, 980],
    ] as const) {
      const oscillator = context.createOscillator();
      const gain = context.createGain();
      oscillator.type = 'square';
      oscillator.frequency.value = frequency;
      gain.gain.setValueAtTime(0.0001, now + offset);
      gain.gain.exponentialRampToValueAtTime(0.07, now + offset + 0.006);
      gain.gain.exponentialRampToValueAtTime(0.0001, now + offset + 0.045);
      oscillator.connect(gain).connect(context.destination);
      oscillator.start(now + offset);
      oscillator.stop(now + offset + 0.05);
    }
    window.setTimeout(() => void context.close(), 500);
  } catch {
    // Audio confirmation is optional.
  }
}

export default function App() {
  const [settings, setSettings] = useState<AppSettings>(loadSettings);
  const [presets, setPresets] = useState<CameraPreset[]>(loadPresets);
  const [tab, setTab] = useState<Tab>(tabFromHash);
  const [photos, setPhotos] = useState<CapturedPhoto[]>([]);
  const [lastThumbUrl, setLastThumbUrl] = useState<string | null>(null);
  const [capturing, setCapturing] = useState(false);
  const [health, setHealth] = useState<ServerHealth | null>(null);
  const videoRef = useRef<HTMLVideoElement>(null);
  const mainRef = useRef<HTMLElement | null>(null);
  const lastThumbRef = useRef<string | null>(null);
  const lastErrorRef = useRef<string | null>(null);
  const { toasts, push } = useToast();
  const battery = useBattery();

  const patchSettings = useCallback((patch: Partial<AppSettings>) => {
    setSettings((current) => ({ ...current, ...patch }));
  }, []);

  useEffect(() => {
    saveSettings(settings);
  }, [settings]);

  useEffect(() => {
    savePresets(presets);
  }, [presets]);

  const camera = useCamera(settings, patchSettings);
  const broadcaster = useBroadcaster(settings, camera.stream, camera.videoTrack, camera.audioTrack);

  const refreshGallery = useCallback(async () => {
    try {
      const next = await listPhotos();
      setPhotos(next);
      if (next[0]) {
        const url = URL.createObjectURL(next[0].thumbnail);
        if (lastThumbRef.current) URL.revokeObjectURL(lastThumbRef.current);
        lastThumbRef.current = url;
        setLastThumbUrl(url);
      }
    } catch {
      push('Local photo storage is unavailable in this browser.', 'error');
    }
  }, [push]);

  useEffect(() => {
    void refreshGallery();
    return () => {
      if (lastThumbRef.current) URL.revokeObjectURL(lastThumbRef.current);
    };
  }, [refreshGallery]);

  useEffect(() => {
    let cancelled = false;
    const loadHealth = async () => {
      try {
        const response = await fetch('/api/health', { cache: 'no-store' });
        const body = (await response.json()) as ServerHealth;
        if (!cancelled) setHealth(body);
      } catch {
        if (!cancelled) setHealth(null);
      }
    };
    void loadHealth();
    const timer = window.setInterval(() => void loadHealth(), 60_000);
    return () => {
      cancelled = true;
      window.clearInterval(timer);
    };
  }, []);

  useEffect(() => {
    const onHashChange = () => setTab(tabFromHash());
    window.addEventListener('hashchange', onHashChange);
    return () => window.removeEventListener('hashchange', onHashChange);
  }, []);

  const navigate = useCallback((next: Tab) => {
    setTab(next);
    window.history.replaceState(null, '', `#${next}`);
    mainRef.current?.scrollTo({ top: 0, behavior: 'instant' as ScrollBehavior });
  }, []);

  useEffect(() => {
    if (broadcaster.error && broadcaster.error !== lastErrorRef.current && broadcaster.phase === 'error') {
      lastErrorRef.current = broadcaster.error;
      push(broadcaster.error, 'error');
    }
    if (!broadcaster.error) lastErrorRef.current = null;
  }, [broadcaster.error, broadcaster.phase, push]);

  const onCapture = useCallback(async () => {
    if (capturing || !videoRef.current) return;
    setCapturing(true);
    try {
      const result = await capturePhoto(
        videoRef.current,
        camera.videoTrack,
        camera.capabilities.width?.max ?? camera.snapshot?.width,
        camera.capabilities.height?.max ?? camera.snapshot?.height,
      );
      const photo = await savePhoto({
        blob: result.blob,
        thumbnail: result.thumbnail,
        width: result.width,
        height: result.height,
        createdAt: Date.now(),
      });
      const url = URL.createObjectURL(photo.thumbnail);
      if (lastThumbRef.current) URL.revokeObjectURL(lastThumbRef.current);
      lastThumbRef.current = url;
      setLastThumbUrl(url);
      setPhotos((current) => [photo, ...current]);
      if (settings.saveCapturesToDevice) {
        const stamp = new Date(photo.createdAt).toISOString().replace(/[:.]/g, '-');
        downloadBlob(photo.blob, `camlink-${stamp}.jpg`);
      }
      if (settings.shutterSound) shutterTone();
      push(
        settings.saveCapturesToDevice
          ? `Saved to device · ${result.width}×${result.height}`
          : `Captured ${result.width}×${result.height}`,
        'success',
      );
    } catch (failure) {
      push(failure instanceof Error ? failure.message : 'Photo capture failed.', 'error');
    } finally {
      setCapturing(false);
    }
  }, [
    camera.capabilities.height?.max,
    camera.capabilities.width?.max,
    camera.snapshot?.height,
    camera.snapshot?.width,
    camera.videoTrack,
    capturing,
    push,
    settings.shutterSound,
    settings.saveCapturesToDevice,
  ]);

  const startBroadcast = useCallback(async () => {
    if (camera.status !== 'ready') {
      push('Camera is not ready yet.', 'error');
      return;
    }
    await broadcaster.start();
  }, [broadcaster, camera.status, push]);

  const applyPreset = useCallback(
    (preset: CameraPreset) => {
      setSettings((current) => ({ ...current, ...preset.settings }));
      navigate('camera');
    },
    [navigate],
  );

  const savePreset = useCallback((preset: CameraPreset) => {
    setPresets((current) => [...current, preset]);
  }, []);

  const deletePreset = useCallback((id: string) => {
    setPresets((current) => current.filter((preset) => preset.id !== id));
  }, []);

  const resetSettings = useCallback(() => {
    setSettings({ ...DEFAULT_SETTINGS });
  }, []);

  const clearGallery = useCallback(async () => {
    await clearPhotos();
    setPhotos([]);
    if (lastThumbRef.current) URL.revokeObjectURL(lastThumbRef.current);
    lastThumbRef.current = null;
    setLastThumbUrl(null);
  }, []);

  const galleryBytes = photos.reduce((sum, photo) => sum + photo.blob.size, 0);
  const live = broadcaster.phase === 'live' || broadcaster.phase === 'paused' || broadcaster.phase === 'reconnecting';

  return (
    <TooltipProvider delayDuration={250}>
      <div className="app-shell">
      <main className="app-main" ref={mainRef}>
        {tab === 'camera' ? (
          <CameraScreen
            camera={camera}
            broadcaster={broadcaster}
            settings={settings}
            patchSettings={patchSettings}
            videoRef={videoRef}
            battery={battery}
            capturing={capturing}
            lastThumbUrl={lastThumbUrl}
            onCapture={() => void onCapture()}
            onOpenConnections={() => navigate('connections')}
            onOpenGallery={() => navigate('gallery')}
            onOpenSettings={() => navigate('settings')}
            toast={push}
          />
        ) : null}
        {tab === 'connections' ? (
          <ConnectionsScreen
            broadcaster={broadcaster}
            camera={camera}
            settings={settings}
            onStart={startBroadcast}
            onOpenStudio={() => navigate('camera')}
            toast={push}
          />
        ) : null}
        {tab === 'presets' ? (
          <PresetsScreen
            presets={presets}
            settings={settings}
            onApply={applyPreset}
            onSave={savePreset}
            onDelete={deletePreset}
            toast={push}
          />
        ) : null}
        {tab === 'gallery' ? (
          <GalleryScreen
            photos={photos}
            onRefresh={refreshGallery}
            onOpenCamera={() => navigate('camera')}
            toast={push}
          />
        ) : null}
        {tab === 'settings' ? (
          <SettingsScreen
            settings={settings}
            patchSettings={patchSettings}
            camera={camera}
            broadcaster={broadcaster}
            health={health}
            galleryBytes={galleryBytes}
            galleryCount={photos.length}
            onClearGallery={clearGallery}
            onResetSettings={resetSettings}
            toast={push}
          />
        ) : null}
      </main>
      <BottomNav active={tab} onChange={navigate} live={live} />
        <ToastStack toasts={toasts} />
      </div>
    </TooltipProvider>
  );
}
