export interface CapturedPhoto {
  id: string;
  blob: Blob;
  thumbnail: Blob;
  width: number;
  height: number;
  createdAt: number;
  sessionId?: string;
}

interface PhotoRecord extends CapturedPhoto {}

const DB_NAME = 'camlink-gallery';
const DB_VERSION = 1;
const STORE = 'photos';

function openDb(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    const request = indexedDB.open(DB_NAME, DB_VERSION);
    request.onupgradeneeded = () => {
      const db = request.result;
      if (!db.objectStoreNames.contains(STORE)) {
        const store = db.createObjectStore(STORE, { keyPath: 'id' });
        store.createIndex('createdAt', 'createdAt');
      }
    };
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error ?? new Error('Unable to open photo gallery.'));
  });
}

function txDone(tx: IDBTransaction): Promise<void> {
  return new Promise((resolve, reject) => {
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error ?? new Error('Gallery transaction failed.'));
    tx.onabort = () => reject(tx.error ?? new Error('Gallery transaction aborted.'));
  });
}

export async function savePhoto(record: Omit<CapturedPhoto, 'id'>): Promise<CapturedPhoto> {
  const id = crypto.randomUUID();
  const photo: PhotoRecord = { ...record, id };
  const db = await openDb();
  try {
    const tx = db.transaction(STORE, 'readwrite');
    tx.objectStore(STORE).put(photo);
    await txDone(tx);
    return photo;
  } finally {
    db.close();
  }
}

export async function listPhotos(): Promise<CapturedPhoto[]> {
  const db = await openDb();
  try {
    const tx = db.transaction(STORE, 'readonly');
    const request = tx.objectStore(STORE).getAll();
    const result = await new Promise<CapturedPhoto[]>((resolve, reject) => {
      request.onsuccess = () => resolve(request.result as CapturedPhoto[]);
      request.onerror = () => reject(request.error ?? new Error('Unable to read gallery.'));
    });
    return result.sort((a, b) => b.createdAt - a.createdAt);
  } finally {
    db.close();
  }
}

export async function deletePhoto(id: string): Promise<void> {
  const db = await openDb();
  try {
    const tx = db.transaction(STORE, 'readwrite');
    tx.objectStore(STORE).delete(id);
    await txDone(tx);
  } finally {
    db.close();
  }
}

export async function clearPhotos(): Promise<void> {
  const db = await openDb();
  try {
    const tx = db.transaction(STORE, 'readwrite');
    tx.objectStore(STORE).clear();
    await txDone(tx);
  } finally {
    db.close();
  }
}

export async function galleryUsage(): Promise<{ count: number; bytes: number }> {
  const photos = await listPhotos();
  return { count: photos.length, bytes: photos.reduce((sum, photo) => sum + photo.blob.size, 0) };
}

interface ImageCaptureLike {
  takePhoto(settings?: { imageWidth?: number; imageHeight?: number }): Promise<Blob>;
}

interface ImageCaptureCtor {
  new (track: MediaStreamTrack): ImageCaptureLike;
}

export interface CaptureResult {
  blob: Blob;
  thumbnail: Blob;
  width: number;
  height: number;
}

function canvasToBlob(canvas: HTMLCanvasElement, type = 'image/jpeg', quality = 0.9): Promise<Blob> {
  return new Promise((resolve, reject) => {
    canvas.toBlob(
      (blob) => (blob ? resolve(blob) : reject(new Error('Unable to encode photograph.'))),
      type,
      quality,
    );
  });
}

async function makeThumbnail(blob: Blob, maxSize = 480): Promise<Blob> {
  const bitmap = await createImageBitmap(blob);
  try {
    const scale = Math.min(1, maxSize / Math.max(bitmap.width, bitmap.height));
    const canvas = document.createElement('canvas');
    canvas.width = Math.max(1, Math.round(bitmap.width * scale));
    canvas.height = Math.max(1, Math.round(bitmap.height * scale));
    const context = canvas.getContext('2d');
    if (!context) throw new Error('Canvas is unavailable.');
    context.drawImage(bitmap, 0, 0, canvas.width, canvas.height);
    return await canvasToBlob(canvas, 'image/jpeg', 0.78);
  } finally {
    bitmap.close();
  }
}

export async function capturePhoto(
  video: HTMLVideoElement,
  track: MediaStreamTrack | null,
  targetWidth?: number,
  targetHeight?: number,
): Promise<CaptureResult> {
  let blob: Blob | null = null;
  let width = 0;
  let height = 0;

  const ImageCaptureClass = (globalThis as unknown as { ImageCapture?: ImageCaptureCtor }).ImageCapture;
  if (track && ImageCaptureClass) {
    try {
      const capture = new ImageCaptureClass(track);
      blob = await capture.takePhoto(
        targetWidth && targetHeight ? { imageWidth: targetWidth, imageHeight: targetHeight } : undefined,
      );
      const bitmap = await createImageBitmap(blob);
      width = bitmap.width;
      height = bitmap.height;
      bitmap.close();
    } catch {
      blob = null;
    }
  }

  if (!blob) {
    if (!video.videoWidth || !video.videoHeight) throw new Error('The camera preview is not ready.');
    width = video.videoWidth;
    height = video.videoHeight;
    const canvas = document.createElement('canvas');
    canvas.width = width;
    canvas.height = height;
    const context = canvas.getContext('2d');
    if (!context) throw new Error('Canvas is unavailable.');
    context.drawImage(video, 0, 0, width, height);
    blob = await canvasToBlob(canvas, 'image/jpeg', 0.94);
  }

  return {
    blob,
    thumbnail: await makeThumbnail(blob),
    width,
    height,
  };
}

export function downloadBlob(blob: Blob, filename: string): void {
  const url = URL.createObjectURL(blob);
  const anchor = document.createElement('a');
  anchor.href = url;
  anchor.download = filename;
  document.body.append(anchor);
  anchor.click();
  anchor.remove();
  setTimeout(() => URL.revokeObjectURL(url), 2000);
}

export async function shareBlob(blob: Blob, filename: string, title: string): Promise<boolean> {
  const file = new File([blob], filename, { type: blob.type || 'image/jpeg' });
  const nav = navigator as Navigator & {
    canShare?: (data?: ShareData) => boolean;
    share?: (data: ShareData) => Promise<void>;
  };
  if (nav.canShare?.({ files: [file] }) && nav.share) {
    try {
      await nav.share({ files: [file], title });
      return true;
    } catch {
      return false;
    }
  }
  return false;
}
