import { useEffect, useRef } from 'react';
import L from 'leaflet';

export interface MapPin {
  id: string;
  lat: number;
  lng: number;
  label: string;
  kind: 'restaurant' | 'rider' | 'customer';
}

interface LiveMapProps {
  center: [number, number];
  zoom?: number;
  pins: MapPin[];
  routePoints?: Array<[number, number]>;
  heightClass?: string;
}

const PIN_STYLES: Record<MapPin['kind'], { bg: string; emoji: string }> = {
  restaurant: { bg: '#e23744', emoji: 'R' },
  rider: { bg: '#16a34a', emoji: 'B' },
  customer: { bg: '#18181b', emoji: 'C' },
};

export function LiveMap({ center, zoom = 14, pins, routePoints, heightClass = 'h-72' }: LiveMapProps) {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const mapRef = useRef<L.Map | null>(null);
  const layerRef = useRef<L.LayerGroup | null>(null);

  useEffect(() => {
    if (!containerRef.current || mapRef.current) return;
    const map = L.map(containerRef.current, { scrollWheelZoom: false }).setView(center, zoom);
    L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png', {
      attribution: '&copy; OpenStreetMap contributors',
      maxZoom: 19,
    }).addTo(map);
    layerRef.current = L.layerGroup().addTo(map);
    mapRef.current = map;

    return () => {
      map.remove();
      mapRef.current = null;
      layerRef.current = null;
    };
  }, []);

  useEffect(() => {
    const map = mapRef.current;
    const layer = layerRef.current;
    if (!map || !layer) return;

    layer.clearLayers();

    if (routePoints && routePoints.length >= 2) {
      L.polyline(routePoints, {
        color: '#e23744',
        weight: 3,
        dashArray: '8 6',
        opacity: 0.75,
      }).addTo(layer);
    }

    const bounds: L.LatLngExpression[] = [];
    for (const pin of pins) {
      if (!Number.isFinite(pin.lat) || !Number.isFinite(pin.lng)) continue;
      const st = PIN_STYLES[pin.kind];
      const icon = L.divIcon({
        className: 'tomato-map-pin',
        html: `<div style="width:28px;height:28px;border-radius:9999px;background:${st.bg};color:#fff;font-weight:700;font-size:12px;display:flex;align-items:center;justify-content:center;border:2.5px solid #fff;box-shadow:0 3px 10px rgba(0,0,0,0.22);">${st.emoji}</div>`,
        iconSize: [28, 28],
        iconAnchor: [14, 14],
      });
      L.marker([pin.lat, pin.lng], { icon }).bindPopup(`<b>${pin.label}</b>`).addTo(layer);
      bounds.push([pin.lat, pin.lng]);
    }

    if (bounds.length >= 2) {
      map.fitBounds(L.latLngBounds(bounds).pad(0.25), { maxZoom: 15, animate: true });
    } else if (bounds.length === 1) {
      map.setView(bounds[0], zoom, { animate: true });
    }
  }, [pins, routePoints, zoom]);

  return <div ref={containerRef} className={`w-full rounded-2xl border border-warm-border ${heightClass}`} />;
}
