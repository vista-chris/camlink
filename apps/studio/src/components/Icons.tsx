import type { SVGProps } from 'react';

export type IconName =
  | 'camera'
  | 'camera-off'
  | 'radio'
  | 'wifi'
  | 'wifi-off'
  | 'sliders'
  | 'images'
  | 'settings'
  | 'switch-camera'
  | 'flash'
  | 'focus'
  | 'sun'
  | 'lock'
  | 'unlock'
  | 'grid'
  | 'shield'
  | 'mic'
  | 'mic-off'
  | 'volume'
  | 'volume-x'
  | 'copy'
  | 'check'
  | 'qr'
  | 'external'
  | 'refresh'
  | 'trash'
  | 'link'
  | 'battery'
  | 'chevron-right'
  | 'chevron-down'
  | 'play'
  | 'square'
  | 'circle'
  | 'download'
  | 'share'
  | 'x'
  | 'plus'
  | 'save'
  | 'bookmark'
  | 'activity'
  | 'clock'
  | 'users'
  | 'monitor'
  | 'cable'
  | 'ndi'
  | 'layers'
  | 'palette'
  | 'gauge'
  | 'info'
  | 'warning'
  | 'loader'
  | 'pause'
  | 'zap'
  | 'thermometer'
  | 'signal'
  | 'eye'
  | 'eye-off'
  | 'scan'
  | 'reset'
  | 'fullscreen'
  | 'key'
  | 'database'
  | 'hard-drive'
  | 'arrow-left'
  | 'stop'
  | 'cast'
  | 'compass'
  | 'sparkles'
  | 'palette-off'
  | 'film'
  | 'aperture'
  | 'more'
  | 'circle-check';

const paths: Record<IconName, React.ReactNode> = {
  camera: (
    <>
      <path d="M14.5 4h-5L8 6H4a2 2 0 0 0-2 2v10a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-4l-1.5-2Z" />
      <circle cx="12" cy="13" r="3.5" />
    </>
  ),
  'camera-off': (
    <>
      <path d="M10.7 5.3 11.5 4h1l1.5 2h4a2 2 0 0 1 2 2v8" />
      <path d="M18 20H4a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h1" />
      <path d="m2 2 20 20" />
      <path d="M9.5 9.5a3.5 3.5 0 0 0 5 5" />
    </>
  ),
  radio: (
    <>
      <circle cx="12" cy="12" r="2" />
      <path d="M4.9 19.1a10 10 0 0 1 0-14.2M19.1 4.9a10 10 0 0 1 0 14.2M7.8 16.2a6 6 0 0 1 0-8.4M16.2 7.8a6 6 0 0 1 0 8.4" />
    </>
  ),
  wifi: (
    <>
      <path d="M5 12.6a11 11 0 0 1 14 0M8.5 16a6 6 0 0 1 7 0M12 20h.01M2 9a16 16 0 0 1 20 0" />
    </>
  ),
  'wifi-off': (
    <>
      <path d="m2 2 20 20M8.5 16a6 6 0 0 1 7 0M12 20h.01M5 12.6a11 11 0 0 1 5-2.5M16.7 12a11 11 0 0 1 2.3.6M2 9a16 16 0 0 1 4-2.7M22 9a16 16 0 0 1-4-2.7" />
    </>
  ),
  sliders: (
    <>
      <path d="M4 21v-7M4 10V3M12 21v-9M12 8V3M20 21v-5M20 12V3" />
      <path d="M1 14h6M9 8h6M17 16h6" />
    </>
  ),
  images: (
    <>
      <rect x="3" y="3" width="18" height="18" rx="2" />
      <circle cx="8.5" cy="8.5" r="1.5" />
      <path d="m21 15-5-5L5 21" />
    </>
  ),
  settings: (
    <>
      <path d="M12.2 2h-.4a2 2 0 0 0-2 2v.2a2 2 0 0 1-1 1.7l-.4.2a2 2 0 0 1-2 0l-.2-.1a2 2 0 0 0-2.7.7l-.2.4a2 2 0 0 0 .7 2.7l.2.1a2 2 0 0 1 1 1.7v.4a2 2 0 0 1-1 1.7l-.2.1a2 2 0 0 0-.7 2.7l.2.4a2 2 0 0 0 2.7.7l.2-.1a2 2 0 0 1 2 0l.4.2a2 2 0 0 1 1 1.7v.2a2 2 0 0 0 2 2h.4a2 2 0 0 0 2-2v-.2a2 2 0 0 1 1-1.7l.4-.2a2 2 0 0 1 2 0l.2.1a2 2 0 0 0 2.7-.7l.2-.4a2 2 0 0 0-.7-2.7l-.2-.1a2 2 0 0 1-1-1.7v-.4a2 2 0 0 1 1-1.7l.2-.1a2 2 0 0 0 .7-2.7l-.2-.4a2 2 0 0 0-2.7-.7l-.2.1a2 2 0 0 1-2 0l-.4-.2a2 2 0 0 1-1-1.7V4a2 2 0 0 0-2-2Z" />
      <circle cx="12" cy="12" r="3" />
    </>
  ),
  'switch-camera': (
    <>
      <path d="M14.5 4h-5L8 6H4a2 2 0 0 0-2 2v10a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-4l-1.5-2Z" />
      <path d="M8 11.5h7.5L13 9M16 14.5H8.5L11 17" />
    </>
  ),
  flash: <path d="M13 2 4.5 13H11l-1 9 8.5-11H12l1-9Z" />,
  focus: (
    <>
      <path d="M3 7V5a2 2 0 0 1 2-2h2M17 3h2a2 2 0 0 1 2 2v2M21 17v2a2 2 0 0 1-2 2h-2M7 21H5a2 2 0 0 1-2-2v-2" />
      <circle cx="12" cy="12" r="3" />
    </>
  ),
  sun: (
    <>
      <circle cx="12" cy="12" r="4" />
      <path d="M12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4" />
    </>
  ),
  lock: (
    <>
      <rect x="4" y="10" width="16" height="11" rx="2" />
      <path d="M8 10V7a4 4 0 0 1 8 0v3M12 15v2" />
    </>
  ),
  unlock: (
    <>
      <rect x="4" y="10" width="16" height="11" rx="2" />
      <path d="M8 10V7a4 4 0 0 1 7.5-2M12 15v2" />
    </>
  ),
  grid: (
    <>
      <rect x="3" y="3" width="18" height="18" rx="2" />
      <path d="M9 3v18M15 3v18M3 9h18M3 15h18" />
    </>
  ),
  shield: (
    <>
      <path d="M12 22s8-3.5 8-10V5l-8-3-8 3v7c0 6.5 8 10 8 10Z" />
      <path d="m9 12 2 2 4-4" />
    </>
  ),
  mic: (
    <>
      <rect x="9" y="2" width="6" height="12" rx="3" />
      <path d="M5 10v2a7 7 0 0 0 14 0v-2M12 19v3M8 22h8" />
    </>
  ),
  'mic-off': (
    <>
      <path d="M9 9v3a3 3 0 0 0 4.2 2.8M15 10V5a3 3 0 0 0-5.8-1M5 10v2a7 7 0 0 0 11.3 5.6M19 10v2a7 7 0 0 1-.7 3M12 19v3M8 22h8M2 2l20 20" />
    </>
  ),
  volume: (
    <>
      <path d="M11 5 6 9H3v6h3l5 4V5Z" />
      <path d="M15 9a4 4 0 0 1 0 6M18 6a8 8 0 0 1 0 12" />
    </>
  ),
  'volume-x': (
    <>
      <path d="M11 5 6 9H3v6h3l5 4V5Z" />
      <path d="m16 9 5 6M21 9l-5 6" />
    </>
  ),
  copy: (
    <>
      <rect x="8" y="8" width="13" height="13" rx="2" />
      <path d="M16 8V5a2 2 0 0 0-2-2H5a2 2 0 0 0-2 2v9a2 2 0 0 0 2 2h3" />
    </>
  ),
  check: <path d="m4 12 5 5L20 6" />,
  qr: (
    <>
      <rect x="3" y="3" width="6" height="6" rx="1" />
      <rect x="15" y="3" width="6" height="6" rx="1" />
      <rect x="3" y="15" width="6" height="6" rx="1" />
      <path d="M15 15h2v2h-2zM21 15v2M15 21h2M21 21h.01M21 18h.01" />
    </>
  ),
  external: (
    <>
      <path d="M15 3h6v6M10 14 21 3M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6" />
    </>
  ),
  refresh: (
    <>
      <path d="M21 12a9 9 0 1 1-2.6-6.4M21 3v6h-6" />
    </>
  ),
  trash: (
    <>
      <path d="M3 6h18M8 6V4a1 1 0 0 1 1-1h6a1 1 0 0 1 1 1v2M19 6l-1 15a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6M10 11v6M14 11v6" />
    </>
  ),
  link: (
    <>
      <path d="M10 13a5 5 0 0 0 7.5.5l2-2a5 5 0 0 0-7-7l-1.2 1.2" />
      <path d="M14 11a5 5 0 0 0-7.5-.5l-2 2a5 5 0 0 0 7 7l1.2-1.2" />
    </>
  ),
  battery: (
    <>
      <rect x="2" y="7" width="18" height="10" rx="2" />
      <path d="M22 11v2M5 10h8" />
    </>
  ),
  'chevron-right': <path d="m9 18 6-6-6-6" />,
  'chevron-down': <path d="m6 9 6 6 6-6" />,
  play: <path d="m6 3 15 9-15 9V3Z" />,
  square: <rect x="5" y="5" width="14" height="14" rx="2" />,
  circle: <circle cx="12" cy="12" r="9" />,
  download: (
    <>
      <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M7 10l5 5 5-5M12 15V3" />
    </>
  ),
  share: (
    <>
      <circle cx="18" cy="5" r="3" />
      <circle cx="6" cy="12" r="3" />
      <circle cx="18" cy="19" r="3" />
      <path d="m8.6 13.5 6.8 4M15.4 6.5l-6.8 4" />
    </>
  ),
  x: <path d="M18 6 6 18M6 6l12 12" />,
  plus: <path d="M12 5v14M5 12h14" />,
  save: (
    <>
      <path d="M19 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h11l5 5v11a2 2 0 0 1-2 2Z" />
      <path d="M17 21v-8H7v8M7 3v5h8" />
    </>
  ),
  bookmark: <path d="M19 21l-7-5-7 5V5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2v16Z" />,
  activity: <path d="M22 12h-4l-3 9L9 3l-3 9H2" />,
  clock: (
    <>
      <circle cx="12" cy="12" r="9" />
      <path d="M12 7v5l3 2" />
    </>
  ),
  users: (
    <>
      <path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2" />
      <circle cx="9" cy="7" r="4" />
      <path d="M22 21v-2a4 4 0 0 0-3-3.9M16 3.1a4 4 0 0 1 0 7.8" />
    </>
  ),
  monitor: (
    <>
      <rect x="2" y="3" width="20" height="14" rx="2" />
      <path d="M8 21h8M12 17v4" />
    </>
  ),
  cable: (
    <>
      <path d="M17 21v-2a1 1 0 0 0-1-1h-4a1 1 0 0 0-1 1v2M9 3v6M15 3v6M7 9h10v3a5 5 0 0 1-10 0V9Z" />
      <path d="M12 17v4" />
    </>
  ),
  ndi: (
    <>
      <rect x="2" y="6" width="20" height="12" rx="2" />
      <path d="M6 10v4M6 10l3 4v-4M12 10v4M12 10h1.5a2 2 0 0 1 0 4H12M17.5 10v4" />
    </>
  ),
  layers: (
    <>
      <path d="m12 2 9 5-9 5-9-5 9-5Z" />
      <path d="m3 12 9 5 9-5M3 17l9 5 9-5" />
    </>
  ),
  palette: (
    <>
      <path d="M12 22a10 10 0 1 1 10-10c0 2.2-1.8 3-3.5 3H16a2 2 0 0 0-1.5 3.3l.2.3A2 2 0 0 1 13 22h-1Z" />
      <circle cx="7.5" cy="10.5" r=".8" fill="currentColor" />
      <circle cx="12" cy="7.5" r=".8" fill="currentColor" />
      <circle cx="16.5" cy="10.5" r=".8" fill="currentColor" />
    </>
  ),
  'palette-off': (
    <>
      <path d="M12 22a10 10 0 0 1-9.4-13.4M4 4a10 10 0 0 1 15.7 1.4A9.9 9.9 0 0 1 22 12c0 2.2-1.8 3-3.5 3H16a2 2 0 0 0-1.5 3.3l.2.3A2 2 0 0 1 13 22h-1" />
      <path d="m2 2 20 20" />
    </>
  ),
  gauge: (
    <>
      <path d="M3.3 19a10 10 0 1 1 17.4 0" />
      <path d="m12 12 4-4M12 20h.01" />
    </>
  ),
  info: (
    <>
      <circle cx="12" cy="12" r="9" />
      <path d="M12 11v5M12 8h.01" />
    </>
  ),
  warning: (
    <>
      <path d="m10.3 3.8-8 14A2 2 0 0 0 4 21h16a2 2 0 0 0 1.7-3.2l-8-14a2 2 0 0 0-3.4 0Z" />
      <path d="M12 9v4M12 17h.01" />
    </>
  ),
  loader: <path d="M21 12a9 9 0 1 1-6.2-8.6" />,
  pause: (
    <>
      <rect x="6" y="4" width="4" height="16" rx="1" />
      <rect x="14" y="4" width="4" height="16" rx="1" />
    </>
  ),
  zap: <path d="M13 2 3 14h8l-1 8 10-12h-8l1-8Z" />,
  thermometer: (
    <>
      <path d="M14 14.8V4a2 2 0 0 0-4 0v10.8a4 4 0 1 0 4 0Z" />
      <path d="M12 9v6" />
    </>
  ),
  signal: (
    <>
      <path d="M2 20h.01M7 20v-4M12 20v-8M17 20V8M22 4v16" />
    </>
  ),
  eye: (
    <>
      <path d="M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7S2 12 2 12Z" />
      <circle cx="12" cy="12" r="3" />
    </>
  ),
  'eye-off': (
    <>
      <path d="M10.6 5.2A10.9 10.9 0 0 1 12 5c6.5 0 10 7 10 7a18.4 18.4 0 0 1-3 3.8M6.6 6.6A18.5 18.5 0 0 0 2 12s3.5 7 10 7a10.8 10.8 0 0 0 5.4-1.4M2 2l20 20M9.9 9.9a3 3 0 0 0 4.2 4.2" />
    </>
  ),
  scan: (
    <>
      <path d="M3 7V5a2 2 0 0 1 2-2h2M17 3h2a2 2 0 0 1 2 2v2M21 17v2a2 2 0 0 1-2 2h-2M7 21H5a2 2 0 0 1-2-2v-2M7 12h10" />
    </>
  ),
  reset: (
    <>
      <path d="M3 2v6h6M3.5 8a9 9 0 1 1-.4 7.5" />
    </>
  ),
  fullscreen: (
    <>
      <path d="M8 3H5a2 2 0 0 0-2 2v3M16 3h3a2 2 0 0 1 2 2v3M21 16v3a2 2 0 0 1-2 2h-3M8 21H5a2 2 0 0 1-2-2v-3" />
    </>
  ),
  key: (
    <>
      <circle cx="7.5" cy="15.5" r="4.5" />
      <path d="m10.7 12.3 9-9M17 3l4 4M14 6l4 4" />
    </>
  ),
  database: (
    <>
      <ellipse cx="12" cy="5" rx="8" ry="3" />
      <path d="M4 5v14c0 1.7 3.6 3 8 3s8-1.3 8-3V5M4 12c0 1.7 3.6 3 8 3s8-1.3 8-3" />
    </>
  ),
  'hard-drive': (
    <>
      <path d="M2 12h20M5 12V5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2v7M5 12 3 19a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2l-2-7" />
      <path d="M17 16h.01M7 16h.01" />
    </>
  ),
  'arrow-left': <path d="M19 12H5M12 19l-7-7 7-7" />,
  stop: <rect x="6" y="6" width="12" height="12" rx="2" />,
  cast: (
    <>
      <path d="M2 8V6a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-6M2 12a8 8 0 0 1 8 8M2 16a4 4 0 0 1 4 4M2 20h.01" />
    </>
  ),
  compass: (
    <>
      <circle cx="12" cy="12" r="9" />
      <path d="m16 8-2 6-6 2 2-6 6-2Z" />
    </>
  ),
  sparkles: (
    <>
      <path d="m12 3 1.6 4.4L18 9l-4.4 1.6L12 15l-1.6-4.4L6 9l4.4-1.6L12 3ZM19 15l.8 2.2L22 18l-2.2.8L19 21l-.8-2.2L16 18l2.2-.8L19 15ZM5 3l.6 1.4L7 5l-1.4.6L5 7l-.6-1.4L3 5l1.4-.6L5 3Z" />
    </>
  ),
  film: (
    <>
      <rect x="2" y="3" width="20" height="18" rx="2" />
      <path d="M7 3v18M17 3v18M2 9h5M2 15h5M17 9h5M17 15h5" />
    </>
  ),
  aperture: (
    <>
      <circle cx="12" cy="12" r="9" />
      <path d="M14.3 2.6 10.5 9M20.4 8.2h-7.7M20.4 15.8l-3.9-6.7M14.3 21.4l2-6.9M3.6 15.8l3.9-6.7M3.6 8.2l3.9 6.7M6.2 4.8l3.8 6.5" />
    </>
  ),
  more: (
    <>
      <circle cx="5" cy="12" r="1" fill="currentColor" />
      <circle cx="12" cy="12" r="1" fill="currentColor" />
      <circle cx="19" cy="12" r="1" fill="currentColor" />
    </>
  ),
  'circle-check': (
    <>
      <circle cx="12" cy="12" r="9" />
      <path d="m8 12 2.5 2.5L16 9" />
    </>
  ),
};

interface IconProps extends Omit<SVGProps<SVGSVGElement>, 'name'> {
  name: IconName;
  size?: number;
}

export function Icon({ name, size = 20, strokeWidth = 1.8, ...rest }: IconProps) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth={strokeWidth}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
      {...rest}
    >
      {paths[name]}
    </svg>
  );
}

export function BrandMark({ size = 34 }: { size?: number }) {
  return (
    <svg className="brand__mark" width={size} height={size} viewBox="0 0 64 64" aria-hidden="true">
      <rect width="64" height="64" rx="17" fill="#11161D" stroke="#28303B" />
      <circle cx="32" cy="32" r="16.5" fill="none" stroke="#F5B85C" strokeWidth="3.2" />
      <circle cx="32" cy="32" r="7.5" fill="none" stroke="#FF7A1A" strokeWidth="2.6" />
      <path d="M32 15.5v7M48.5 32h-7M32 48.5v-7M15.5 32h7" stroke="#F8FAFC" strokeWidth="2.6" strokeLinecap="round" />
      <circle cx="46" cy="18" r="3.4" fill="#EF4444" />
    </svg>
  );
}
