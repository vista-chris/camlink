import { useMemo, useState } from 'react';
import { Bookmark, Camera, Film, Mic, Plus, Radio, Save, Sparkles, Sun, Trash2, Users } from 'lucide-react';
import type { AppSettings, CameraPreset } from '../lib/settings.ts';
import { BUILT_IN_PRESETS } from '../lib/settings.ts';
import { formatBitrate, resolutionLabel } from '../lib/format.ts';
import { Badge } from './ui/badge.tsx';
import { Button } from './ui/button.tsx';
import { Input } from './ui/input.tsx';
import { Modal } from './ui.tsx';
import { SectionLabel, StudioPage } from './StudioChrome.tsx';
import type { ToastTone } from '../hooks/useToast.ts';

interface Props {
  presets: CameraPreset[];
  settings: AppSettings;
  onApply: (preset: CameraPreset) => void;
  onSave: (preset: CameraPreset) => void;
  onDelete: (id: string) => void;
  toast: (message: string, tone?: ToastTone) => void;
}

const presetIcons = {
  radio: Radio,
  users: Users,
  mic: Mic,
  sun: Sun,
  film: Film,
  camera: Camera,
  sparkles: Sparkles,
} as const;

const iconChoices: Array<keyof typeof presetIcons> = ['radio', 'users', 'mic', 'sun', 'film', 'camera', 'sparkles'];

export function PresetsScreen({ presets, settings, onApply, onSave, onDelete, toast }: Props) {
  const [creating, setCreating] = useState(false);
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [icon, setIcon] = useState<keyof typeof presetIcons>('camera');
  const [deleteId, setDeleteId] = useState<string | null>(null);
  const [applied, setApplied] = useState<string | null>(null);

  const all = useMemo(
    () => [...BUILT_IN_PRESETS, ...presets.map((preset) => ({ ...preset, builtIn: false }))],
    [presets],
  );

  const save = () => {
    const cleanName = name.trim().slice(0, 40);
    if (!cleanName) {
      toast('Give the preset a name.', 'error');
      return;
    }
    onSave({
      id: crypto.randomUUID(),
      name: cleanName,
      description: description.trim().slice(0, 90) || 'Custom camera configuration.',
      icon,
      settings: { ...settings, password: '' },
      createdAt: Date.now(),
    });
    setCreating(false);
    setName('');
    setDescription('');
    setIcon('camera');
    toast('Preset saved', 'success');
  };

  const apply = (preset: CameraPreset) => {
    onApply(preset);
    setApplied(preset.id);
    toast(`${preset.name} applied`, 'success');
    window.setTimeout(() => setApplied(null), 1400);
  };

  return (
    <StudioPage
      eyebrow="Look & feel"
      title="Presets"
      description="Repeatable camera configurations for different productions. Stored locally on this device."
      actions={
        <Button onClick={() => setCreating(true)}>
          <Plus /> Save current
        </Button>
      }
    >
      <div className="pro-panel border-primary/15 bg-primary/[0.035] px-4 py-3 text-[11px] leading-relaxed text-white/55">
        Presets restore resolution, frame rate, bitrate, audio and viewfinder options. Native builds additionally restore
        lens, focus, exposure and color profile when the hardware exposes them. Passwords are never stored.
      </div>

      <SectionLabel action={<span className="font-mono text-[8px] text-white/30">{all.length} configurations</span>}>
        Production presets
      </SectionLabel>

      <div className="pro-preset-grid">
        {all.map((preset) => {
          const merged = { ...settings, ...preset.settings };
          const Icon = presetIcons[preset.icon] ?? Camera;
          return (
            <article className="pro-preset" key={preset.id}>
              <div className="pro-preset__head">
                <span className="pro-preset__icon"><Icon /></span>
                <div className="min-w-0 flex-1">
                  <div className="flex items-center gap-1.5">
                    <span className="pro-preset__name">{preset.name}</span>
                    {preset.builtIn ? <Badge variant="outline" className="px-1 py-0 text-[7px]">Built-in</Badge> : null}
                  </div>
                  <p className="pro-preset__desc">{preset.description}</p>
                </div>
                {preset.builtIn ? null : (
                  <Button variant="ghost" size="icon-sm" aria-label={`Delete ${preset.name}`} onClick={() => setDeleteId(preset.id)}>
                    <Trash2 />
                  </Button>
                )}
              </div>
              <div className="pro-preset__tags">
                <Badge variant="outline">{resolutionLabel(merged.resolutionId)}</Badge>
                <Badge variant="outline">{merged.fps} fps</Badge>
                <Badge variant="outline">{formatBitrate(merged.bitrateKbps)}</Badge>
                <Badge variant="outline">{merged.audioEnabled ? 'Audio on' : 'Silent'}</Badge>
              </div>
              <div className="pro-preset__footer">
                <Button variant={applied === preset.id ? 'secondary' : 'outline'} size="sm" className="w-full justify-start" onClick={() => apply(preset)}>
                  {applied === preset.id ? <Save /> : <PlayIcon />}
                  {applied === preset.id ? 'Applied' : 'Apply preset'}
                </Button>
              </div>
            </article>
          );
        })}

        <button type="button" className="pro-preset border-dashed text-left" onClick={() => setCreating(true)}>
          <div className="pro-preset__head">
            <span className="pro-preset__icon"><Plus /></span>
            <div>
              <span className="pro-preset__name">Save this setup</span>
              <p className="pro-preset__desc">Capture the current camera, audio and stream configuration.</p>
            </div>
          </div>
        </button>
      </div>

      <Modal open={creating} onClose={() => setCreating(false)} title="Save camera preset">
        <div className="flex flex-col gap-4">
          <label className="flex flex-col gap-1.5">
            <span className="pro-eyebrow">Preset name</span>
            <Input value={name} maxLength={40} autoFocus placeholder="e.g. Sunday Service" onChange={(event) => setName(event.target.value)} />
          </label>
          <label className="flex flex-col gap-1.5">
            <span className="pro-eyebrow">Description · optional</span>
            <Input value={description} maxLength={90} placeholder="Wide stage camera, clean audio" onChange={(event) => setDescription(event.target.value)} />
          </label>
          <div className="flex flex-col gap-2">
            <span className="pro-eyebrow">Icon</span>
            <div className="flex flex-wrap gap-1.5">
              {iconChoices.map((choice) => {
                const Icon = presetIcons[choice];
                return (
                  <Button
                    key={choice}
                    variant={icon === choice ? 'camera-active' : 'camera'}
                    size="camera-sm"
                    aria-label={`Choose ${choice} icon`}
                    onClick={() => setIcon(choice)}
                  >
                    <Icon />
                  </Button>
                );
              })}
            </div>
          </div>
          <div className="pro-hint">
            Saves {resolutionLabel(settings.resolutionId)}, {settings.fps} fps, {formatBitrate(settings.bitrateKbps)}, audio{' '}
            {settings.audioEnabled ? 'on' : 'off'}, {settings.grid === 'off' ? 'no grid' : `${settings.grid} grid`}.
          </div>
          <div className="flex flex-col gap-2">
            <Button onClick={save}><Save /> Save preset</Button>
            <Button variant="ghost" onClick={() => setCreating(false)}>Cancel</Button>
          </div>
        </div>
      </Modal>

      <Modal open={deleteId !== null} onClose={() => setDeleteId(null)} title="Delete preset?">
        <p className="text-xs text-muted-foreground">This preset will be removed from this device. Your current camera settings are unchanged.</p>
        <div className="flex flex-col gap-2">
          <Button
            variant="destructive"
            onClick={() => {
              if (deleteId) onDelete(deleteId);
              setDeleteId(null);
              toast('Preset deleted', 'info');
            }}
          >
            <Trash2 /> Delete preset
          </Button>
          <Button variant="ghost" onClick={() => setDeleteId(null)}>Cancel</Button>
        </div>
      </Modal>

      {all.length === 0 ? (
        <div className="pro-empty">
          <span className="pro-empty__icon"><Bookmark /></span>
          <strong>No presets yet</strong>
          <p>Save your current configuration to switch between productions in one tap.</p>
        </div>
      ) : null}
    </StudioPage>
  );
}

function PlayIcon() {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="m7 4 13 8-13 8V4Z" />
    </svg>
  );
}
