import type { FrameRate, ResolutionPresetId } from '../../../../shared/protocol.ts';

export type GridMode = 'off' | 'thirds' | 'crosshair';
export type CodecPreference = 'auto' | 'H264' | 'VP8' | 'VP9' | 'AV1';
export type DegradationPreference = 'balanced' | 'maintain-resolution' | 'maintain-framerate';

export interface AppSettings {
  cameraDeviceId: string | null;
  facing: 'user' | 'environment';
  resolutionId: ResolutionPresetId;
  fps: FrameRate;
  bitrateKbps: number;
  codec: CodecPreference;
  degradation: DegradationPreference;
  audioEnabled: boolean;
  audioDeviceId: string | null;
  noiseSuppression: boolean;
  echoCancellation: boolean;
  autoGainControl: boolean;
  grid: GridMode;
  safeArea: boolean;
  level: boolean;
  mirrorFront: boolean;
  shutterSound: boolean;
  saveCapturesToDevice: boolean;
  thermalGuard: boolean;
  autoReconnect: boolean;
  visibility: 'public' | 'private';
  password: string;
  maxViewers: number;
}

export const DEFAULT_SETTINGS: AppSettings = {
  cameraDeviceId: null,
  facing: 'environment',
  resolutionId: '720p',
  fps: 30,
  bitrateKbps: 3500,
  codec: 'auto',
  degradation: 'balanced',
  audioEnabled: true,
  audioDeviceId: null,
  noiseSuppression: true,
  echoCancellation: true,
  autoGainControl: true,
  grid: 'thirds',
  safeArea: false,
  level: false,
  mirrorFront: false,
  shutterSound: true,
  saveCapturesToDevice: true,
  thermalGuard: true,
  autoReconnect: true,
  visibility: 'public',
  password: '',
  maxViewers: 4,
};

const KEY = 'camlink.settings.v1';

export function loadSettings(): AppSettings {
  try {
    const raw = localStorage.getItem(KEY);
    if (!raw) return { ...DEFAULT_SETTINGS };
    const parsed = JSON.parse(raw) as Partial<AppSettings>;
    return { ...DEFAULT_SETTINGS, ...parsed };
  } catch {
    return { ...DEFAULT_SETTINGS };
  }
}

export function saveSettings(settings: AppSettings): void {
  try {
    localStorage.setItem(KEY, JSON.stringify(settings));
  } catch {
    // Private browsing / full storage: app remains usable.
  }
}

/* ------------------------------------------------------------------ */
/* Presets                                                             */
/* ------------------------------------------------------------------ */

export interface CameraPreset {
  id: string;
  name: string;
  description: string;
  icon: 'radio' | 'users' | 'mic' | 'sun' | 'film' | 'camera' | 'sparkles';
  settings: Partial<AppSettings>;
  createdAt: number;
  builtIn?: boolean;
}

const PRESET_KEY = 'camlink.presets.v1';

export const BUILT_IN_PRESETS: CameraPreset[] = [
  {
    id: 'church',
    name: 'Church Livestream',
    description: 'Stable 1080p, wide view, clean audio for long services.',
    icon: 'radio',
    settings: { resolutionId: '720p', fps: 30, bitrateKbps: 4200, audioEnabled: true, grid: 'thirds', maxViewers: 4 },
    createdAt: 0,
    builtIn: true,
  },
  {
    id: 'interview',
    name: 'Interview',
    description: 'Portrait-friendly framing, locked exposure, natural color.',
    icon: 'users',
    settings: { resolutionId: '720p', fps: 30, bitrateKbps: 4000, grid: 'thirds', safeArea: true },
    createdAt: 0,
    builtIn: true,
  },
  {
    id: 'podcast',
    name: 'Podcast',
    description: 'Audio-first setup with noise reduction and 30 fps.',
    icon: 'mic',
    settings: { resolutionId: '720p', fps: 30, bitrateKbps: 3000, audioEnabled: true, noiseSuppression: true },
    createdAt: 0,
    builtIn: true,
  },
  {
    id: 'outdoor',
    name: 'Outdoor Event',
    description: 'Higher bitrate and 60 fps for motion. Watch thermal load.',
    icon: 'sun',
    settings: { resolutionId: '720p', fps: 60, bitrateKbps: 6000, grid: 'off' },
    createdAt: 0,
    builtIn: true,
  },
  {
    id: 'studio',
    name: 'Studio',
    description: '2K detail for controlled lighting and a fixed frame.',
    icon: 'film',
    settings: { resolutionId: '1440p', fps: 30, bitrateKbps: 9000, grid: 'crosshair', safeArea: true },
    createdAt: 0,
    builtIn: true,
  },
  {
    id: 'product',
    name: 'Product Showcase',
    description: 'Macro-friendly, 4K where supported, no overlays.',
    icon: 'camera',
    settings: { resolutionId: '2160p', fps: 24, bitrateKbps: 14000, grid: 'off' },
    createdAt: 0,
    builtIn: true,
  },
];

export function loadPresets(): CameraPreset[] {
  try {
    const raw = localStorage.getItem(PRESET_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw) as CameraPreset[];
    return Array.isArray(parsed) ? parsed : [];
  } catch {
    return [];
  }
}

export function savePresets(presets: CameraPreset[]): void {
  try {
    localStorage.setItem(PRESET_KEY, JSON.stringify(presets));
  } catch {
    // Ignore quota errors.
  }
}
