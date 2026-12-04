import { useEffect, useState } from 'react';

interface BatteryManager extends EventTarget {
  level: number;
  charging: boolean;
  addEventListener(type: string, listener: () => void): void;
  removeEventListener(type: string, listener: () => void): void;
}

interface BatteryNavigator extends Navigator {
  getBattery?: () => Promise<BatteryManager>;
}

export function useBattery(): { level: number | null; charging: boolean; supported: boolean } {
  const [level, setLevel] = useState<number | null>(null);
  const [charging, setCharging] = useState(false);
  const [supported, setSupported] = useState(false);

  useEffect(() => {
    const nav = navigator as BatteryNavigator;
    if (!nav.getBattery) return;
    let battery: BatteryManager | null = null;
    let cancelled = false;
    const update = () => {
      if (!battery) return;
      setLevel(Math.round(battery.level * 100));
      setCharging(battery.charging);
    };
    nav
      .getBattery()
      .then((manager) => {
        if (cancelled) return;
        battery = manager;
        setSupported(true);
        update();
        manager.addEventListener('levelchange', update);
        manager.addEventListener('chargingchange', update);
      })
      .catch(() => setSupported(false));
    return () => {
      cancelled = true;
      if (battery) {
        battery.removeEventListener('levelchange', update);
        battery.removeEventListener('chargingchange', update);
      }
    };
  }, []);

  return { level, charging, supported };
}
