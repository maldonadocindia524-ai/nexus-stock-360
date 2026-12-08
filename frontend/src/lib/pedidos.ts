/** Tipos de la API de pedidos web con reserva (ver PedidoDtos.java, HU-05). */

import type { ProductoResumen } from "./inventario";

export type EstadoPedido = "PENDIENTE_PAGO" | "PAGADO" | "CANCELADO" | "EXPIRADO";
export type EstadoReserva = "ACTIVA" | "CONFIRMADA" | "LIBERADA" | "VENCIDA";

export type Reserva = { id: number; ubicacion: string; cantidad: number; numeroSerie: string | null; estado: EstadoReserva };

export type LineaPedido = {
  producto: ProductoResumen;
  cantidad: number;
  precioUnitario: number;
  subtotal: number;
  reservas: Reserva[];
};

export type Pedido = {
  id: number;
  codigo: string;
  estado: EstadoPedido;
  cliente: string;
  total: number;
  creadoEn: string;
  venceEn: string | null;
  lineas: LineaPedido[];
};

export const NOMBRE_ESTADO_PEDIDO: Record<EstadoPedido, string> = {
  PENDIENTE_PAGO: "Pendiente de pago",
  PAGADO: "Pagado",
  CANCELADO: "Cancelado",
  EXPIRADO: "Reserva vencida",
};

export const COLOR_ESTADO_PEDIDO: Record<EstadoPedido, string> = {
  PENDIENTE_PAGO: "bg-amber-50 text-amber-900",
  PAGADO: "bg-emerald-50 text-emerald-800",
  CANCELADO: "bg-slate-200 text-slate-700",
  EXPIRADO: "bg-slate-200 text-slate-700",
};

const formatoHora = new Intl.DateTimeFormat("es-CL", { timeStyle: "short", timeZone: "America/Santiago" });

/** Hora local de Chile, por ejemplo «19:31». */
export function hora(iso: string): string {
  return formatoHora.format(new Date(iso));
}

/** Tiempo restante legible, por ejemplo «14:05». */
export function restante(milisegundos: number): string {
  const segundos = Math.max(Math.ceil(milisegundos / 1000), 0);
  return `${Math.floor(segundos / 60)}:${String(segundos % 60).padStart(2, "0")}`;
}
