import { useEffect, useMemo, useState } from 'react';
import { Camera, Download, HardDrive, Images, Share2, Trash2, X } from 'lucide-react';
import type { CapturedPhoto } from '../lib/gallery.ts';
import { deletePhoto, downloadBlob, shareBlob } from '../lib/gallery.ts';
import { formatBytes } from '../lib/format.ts';
import { Badge } from './ui/badge.tsx';
import { Button } from './ui/button.tsx';
import { Modal } from './ui.tsx';
import { MetricTile, SectionLabel, StudioPage } from './StudioChrome.tsx';
import type { ToastTone } from '../hooks/useToast.ts';

interface Props {
  photos: CapturedPhoto[];
  onRefresh: () => Promise<void>;
  onOpenCamera: () => void;
  toast: (message: string, tone?: ToastTone) => void;
}

function useObjectUrl(blob: Blob | null): string | null {
  const [url, setUrl] = useState<string | null>(null);
  useEffect(() => {
    if (!blob) {
      setUrl(null);
      return;
    }
    const next = URL.createObjectURL(blob);
    setUrl(next);
    return () => URL.revokeObjectURL(next);
  }, [blob]);
  return url;
}

function relativeAge(createdAt: number): string {
  const seconds = Math.max(0, Math.floor((Date.now() - createdAt) / 1000));
  if (seconds < 60) return 'just now';
  const minutes = Math.floor(seconds / 60);
  if (minutes < 60) return `${minutes}m ago`;
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return `${hours}h ago`;
  return `${Math.floor(hours / 24)}d ago`;
}

export function GalleryScreen({ photos, onRefresh, onOpenCamera, toast }: Props) {
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [confirmClear, setConfirmClear] = useState(false);
  const selected = photos.find((photo) => photo.id === selectedId) ?? null;
  const selectedUrl = useObjectUrl(selected?.blob ?? null);
  const bytes = useMemo(() => photos.reduce((sum, photo) => sum + photo.blob.size, 0), [photos]);

  const removeSelected = async () => {
    if (!selected) return;
    await deletePhoto(selected.id);
    setSelectedId(null);
    await onRefresh();
    toast('Photo deleted', 'info');
  };

  const share = async () => {
    if (!selected) return;
    const ok = await shareBlob(selected.blob, `camlink-${selected.id}.jpg`, 'CamLink capture');
    if (!ok) {
      downloadBlob(selected.blob, `camlink-${selected.id}.jpg`);
      toast('Sharing unavailable — photo downloaded instead.', 'info');
    }
  };

  return (
    <StudioPage
      eyebrow="Captures"
      title="Gallery"
      description="Photos are captured without interrupting the stream and saved on this device. Native builds write to Photos/MediaStore. Nothing is uploaded."
      actions={
        photos.length > 0 ? (
          <Button variant="outline" size="sm" onClick={() => setConfirmClear(true)}>
            <Trash2 /> Clear gallery
          </Button>
        ) : null
      }
    >
      <div className="grid grid-cols-2 gap-2 lg:grid-cols-4">
        <MetricTile label="Captures" value={photos.length} tone="accent" />
        <MetricTile label="On this device" value={formatBytes(bytes)} />
        <MetricTile label="Quality" value="Highest available" />
        <MetricTile label="Stream impact" value="None" tone="success" />
      </div>

      <SectionLabel action={<Badge variant="outline"><HardDrive /> Local only</Badge>}>Recent captures</SectionLabel>

      {photos.length === 0 ? (
        <div className="pro-empty">
          <span className="pro-empty__icon"><Images /></span>
          <strong>No captures yet</strong>
          <p>Use the shutter in the viewfinder. Photos keep full resolution and never pass through the streaming pipeline.</p>
          <Button size="sm" onClick={onOpenCamera}><Camera /> Open camera</Button>
        </div>
      ) : (
        <div className="pro-gallery">
          {photos.map((photo) => (
            <GalleryThumb key={photo.id} photo={photo} onOpen={() => setSelectedId(photo.id)} />
          ))}
        </div>
      )}

      {selected && selectedUrl ? (
        <div className="lightbox" role="dialog" aria-modal="true" aria-label="Photo preview">
          <div className="lightbox__bar">
            <Button variant="camera" size="camera-sm" aria-label="Close photo" onClick={() => setSelectedId(null)}>
              <X />
            </Button>
            <div className="flex flex-col gap-0.5">
              <strong className="text-xs">{new Date(selected.createdAt).toLocaleString()}</strong>
              <span className="font-mono text-[9px] text-muted-foreground">{selected.width}×{selected.height} · {formatBytes(selected.blob.size)}</span>
            </div>
            <div className="flex-1" />
            <Button variant="camera" size="camera-sm" aria-label="Share photo" onClick={() => void share()}><Share2 /></Button>
            <Button variant="camera" size="camera-sm" aria-label="Download photo" onClick={() => downloadBlob(selected.blob, `camlink-${selected.id}.jpg`)}><Download /></Button>
          </div>
          <img src={selectedUrl} alt={`Capture from ${new Date(selected.createdAt).toLocaleString()}`} />
          <div className="lightbox__bar">
            <Button variant="destructive" size="sm" onClick={() => void removeSelected()}><Trash2 /> Delete</Button>
            <span className="font-mono text-[8px] uppercase tracking-[0.12em] text-white/35">Saved on this device · never uploaded</span>
          </div>
        </div>
      ) : null}

      <Modal open={confirmClear} onClose={() => setConfirmClear(false)} title="Clear all captures?">
        <p className="text-xs text-muted-foreground">This permanently deletes every locally stored photo from the app gallery. Downloaded copies remain in device storage.</p>
        <div className="flex flex-col gap-2">
          <Button
            variant="destructive"
            onClick={async () => {
              for (const photo of photos) await deletePhoto(photo.id);
              await onRefresh();
              setConfirmClear(false);
              toast('Gallery cleared', 'info');
            }}
          >
            <Trash2 /> Delete all photos
          </Button>
          <Button variant="ghost" onClick={() => setConfirmClear(false)}>Cancel</Button>
        </div>
      </Modal>
    </StudioPage>
  );
}

function GalleryThumb({ photo, onOpen }: { photo: CapturedPhoto; onOpen: () => void }) {
  const url = useObjectUrl(photo.thumbnail);
  return (
    <button type="button" className="pro-gallery__item" onClick={onOpen} aria-label={`Open capture from ${new Date(photo.createdAt).toLocaleString()}`}>
      {url ? <img src={url} alt="" loading="lazy" /> : null}
      <span className="pro-gallery__age">{relativeAge(photo.createdAt)}</span>
    </button>
  );
}
