/** Tipos de la API de pedidos web con reserva (ver PedidoDtos.java y PagoDtos.java, HU-05 y HU-10). */

import type { ProductoResumen } from "./inventario";

export type EstadoPedido = "PENDIENTE_PAGO" | "PAGADO" | "CANCELADO" | "EXPIRADO";
export type EstadoReserva = "ACTIVA" | "CONFIRMADA" | "LIBERADA" | "VENCIDA";

export type Reserva = { id: number; ubicacion: string; cantidad: number; numeroSerie: string | null; estado: EstadoReserva };

export type EstadoPago = "PENDIENTE" | "APROBADO" | "RECHAZADO" | "POR_VERIFICAR" | "CANCELADO";

/** Lo que responde la pasarela simulada (HU-10): el sistema no se conecta a una pasarela real. */
export type RespuestaSimulada = "APROBAR" | "RECHAZAR" | "PENDIENTE" | "SIN_RESPUESTA";

export type Pago = {
  id: number;
  codigo: string;
  estado: EstadoPago;
  monto: number;
  pedidoId: number | null;
  ventaId: number | null;
  idempotencyKey: string;
  creadoEn: string;
};

export const OPCIONES_SIMULADOR: { valor: RespuestaSimulada; texto: string }[] = [
  { valor: "APROBAR", texto: "Aprobado" },
  { valor: "RECHAZAR", texto: "Rechazado" },
  { valor: "PENDIENTE", texto: "Pendiente (la pasarela confirma después)" },
  { valor: "SIN_RESPUESTA", texto: "Sin respuesta (queda por verificar)" },
];

export const NOMBRE_ESTADO_PAGO: Record<EstadoPago, string> = {
  PENDIENTE: "Pendiente",
  APROBADO: "Aprobado",
  RECHAZADO: "Rechazado",
  POR_VERIFICAR: "Por verificar",
  CANCELADO: "Cancelado",
};

export const COLOR_ESTADO_PAGO: Record<EstadoPago, string> = {
  PENDIENTE: "bg-amber-50 text-amber-900",
  APROBADO: "bg-emerald-50 text-emerald-800",
  RECHAZADO: "bg-red-50 text-red-800",
  POR_VERIFICAR: "bg-orange-50 text-orange-900",
  CANCELADO: "bg-slate-200 text-slate-700",
};

/** Un pago que todavía espera la respuesta de la pasarela. */
export function pagoEnCurso(pago: Pago): boolean {
  return pago.estado === "PENDIENTE" || pago.estado === "POR_VERIFICAR";
}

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
  pagos: Pago[];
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
