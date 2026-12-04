import { Icon, type IconName } from './Icons.tsx';

export type Tab = 'camera' | 'connections' | 'presets' | 'gallery' | 'settings';

const items: Array<{ id: Tab; label: string; icon: IconName }> = [
  { id: 'camera', label: 'Camera', icon: 'camera' },
  { id: 'connections', label: 'Connect', icon: 'radio' },
  { id: 'presets', label: 'Presets', icon: 'bookmark' },
  { id: 'gallery', label: 'Gallery', icon: 'images' },
  { id: 'settings', label: 'Settings', icon: 'settings' },
];

export function BottomNav({
  active,
  onChange,
  live,
}: {
  active: Tab;
  onChange: (tab: Tab) => void;
  live: boolean;
}) {
  return (
    <nav className="bottom-nav" aria-label="Primary navigation">
      {items.map((item) => (
        <button
          key={item.id}
          type="button"
          className="nav-item"
          aria-current={active === item.id ? 'page' : undefined}
          aria-label={item.label}
          onClick={() => onChange(item.id)}
          style={{ position: 'relative' }}
        >
          <Icon name={item.icon} size={21} />
          <span>{item.label}</span>
          {item.id === 'connections' && live ? (
            <span
              aria-hidden="true"
              style={{
                position: 'absolute',
                top: 7,
                right: '50%',
                marginRight: -17,
                width: 6,
                height: 6,
                borderRadius: '50%',
                background: 'var(--danger)',
                boxShadow: '0 0 0 3px rgba(239,68,68,.16)',
              }}
            />
          ) : null}
        </button>
      ))}
    </nav>
  );
}
