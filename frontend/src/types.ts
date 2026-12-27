export type Role = 'CUSTOMER' | 'RESTAURANT' | 'RIDER' | 'ADMIN';

export interface AuthSession {
  token: string;
  user_id: string;
  actor_id: string | null;
  email: string;
  full_name: string;
  role: Role;
}

export interface Restaurant {
  id: string;
  name: string;
  cuisine: string;
  description: string;
  image_url: string;
  rating: number;
  avg_prep_minutes: number;
  delivery_fee: number;
  address: string;
  lat: number;
  lng: number;
  is_open: boolean;
}

export interface MenuItem {
  id: string;
  restaurant_id: string;
  name: string;
  description: string;
  category: string;
  price: number;
  image_url: string | null;
  is_veg: boolean;
  is_available: boolean;
}

export interface OrderItemDto {
  menu_item_id: string | null;
  name: string;
  quantity: number;
  unit_price: number;
}

export interface OrderHistoryDto {
  from_status: string | null;
  to_status: string;
  actor_role: string;
  note: string;
  created_at: string;
}

export interface Order {
  id: string;
  status: 'PLACED' | 'ACCEPTED' | 'READY' | 'PICKED_UP' | 'DELIVERED' | 'CANCELLED';
  total: number;
  payment_status: 'PENDING' | 'SUCCEEDED' | 'FAILED' | 'REFUNDED';
  customer_id: string;
  restaurant_id: string;
  restaurant_name: string;
  rider_id: string | null;
  delivery_address: string;
  delivery_lat: number;
  delivery_lng: number;
  restaurant_lat: number;
  restaurant_lng: number;
  surge_multiplier: number;
  is_batched: boolean;
  delay_reason: string | null;
  cancellation_reason: string | null;
  distance_km: number;
  eta_seconds: number;
  placed_at: string;
  accepted_at: string | null;
  ready_at: string | null;
  assigned_at: string | null;
  picked_up_at: string | null;
  delivered_at: string | null;
  cancelled_at: string | null;
  updated_at: string;
  items: OrderItemDto[];
  status_history: OrderHistoryDto[];
}

export interface TrackingEvent {
  order_id: string;
  status: string;
  payment_status: string;
  rider_id: string | null;
  rider_lat: number | null;
  rider_lng: number | null;
  rider_online: boolean;
  last_seen_at: string | null;
  restaurant_lat: number;
  restaurant_lng: number;
  delivery_lat: number;
  delivery_lng: number;
  distance_remaining_km: number;
  eta_seconds: number;
  eta_minutes: number;
  eta_method: string;
  is_batched: boolean;
  delay_reason: string | null;
  timestamp: string;
}

export interface RiderOffer {
  offer_id: string;
  order_id: string;
  expires_at: string;
  seconds_remaining: number;
  distance_km: number;
  is_batched: boolean;
  surge_multiplier: number;
  restaurant_name: string;
  restaurant_lat: number;
  restaurant_lng: number;
  delivery_lat: number;
  delivery_lng: number;
  order_total: number;
}

export interface RiderProfile {
  id: string;
  name: string;
  vehicle_type: string;
  capacity: number;
  active_orders: number;
  online: boolean;
  lat: number;
  lng: number;
  active_deliveries: Array<{
    id: string;
    status: string;
    total: number;
    delivery_lat: number;
    delivery_lng: number;
    delivery_address: string;
    is_batched: boolean;
  }>;
}

export interface SupportResponse {
  answer: string;
  mode: string;
  tools_used: string[];
  delay_reason: string;
  timestamp: string;
}

export interface AdminOverview {
  metrics: {
    online_riders: number;
    offline_riders: number;
    total_riders: number;
    active_orders: number;
    unassigned_ready_orders: number;
    delivered_orders: number;
    cancelled_orders: number;
    pending_dispatch_jobs: number;
    capacity_utilization_pct: number;
    avg_dispatch_latency_sec: number;
    offer_acceptance_rate_pct: number;
    offer_timeout_rate_pct: number;
    accepted_offers: number;
    expired_offers: number;
    pending_offers: number;
    surge_multiplier: number;
    active_sse_streams: number;
  };
  riders: Array<{
    id: string;
    name: string;
    lat: number;
    lng: number;
    online: boolean;
    active_orders: number;
    capacity: number;
    last_seen_at: string;
  }>;
  restaurants: Array<{ id: string; name: string; lat: number; lng: number }>;
  unassigned_ready: Array<{ id: string; total: number; ready_at: string; delay_reason: string }>;
  delay_breakdown: Record<string, number>;
  recent_payments: Array<{
    event_id: string;
    order_id: string;
    event_type: string;
    amount: number;
    status: string;
    received_at: string;
  }>;
  timeline: Array<{
    id: string;
    event_type: string;
    order_id: string | null;
    rider_id: string | null;
    severity: string;
    message: string;
    created_at: string;
  }>;
  generated_at: string;
}
