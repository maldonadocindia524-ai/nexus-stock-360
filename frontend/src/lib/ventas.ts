/** Tipos de la API de ventas presenciales (ver VentaDtos.java, HU-09). */

import type { ProductoResumen, Ubicacion } from "./inventario";
import type { Pago } from "./pedidos";

export type EstadoVenta = "PENDIENTE_PAGO" | "CONFIRMADA" | "ANULADA";

export type Dispositivo = { id: number; nombre: string; ubicacion: Ubicacion };

export type LineaVenta = {
  producto: ProductoResumen;
  numeroSerie: string | null;
  cantidad: number;
  precioUnitario: number;
  subtotal: number;
};

/** Comprobante interno de una venta (no es un documento tributario). */
export type Venta = {
  id: number;
  codigo: string;
  canal: "WEB" | "POS" | "POS_OFFLINE";
  estado: EstadoVenta;
  creadoEn: string;
  vendedor: string;
  dispositivo: string | null;
  ubicacion: string | null;
  pedido: string | null;
  total: number;
  lineas: LineaVenta[];
  pagos: Pago[];
};

export const NOMBRE_ESTADO_VENTA: Record<EstadoVenta, string> = {
  PENDIENTE_PAGO: "Pendiente de pago",
  CONFIRMADA: "Pagada",
  ANULADA: "Anulada",
};

export const COLOR_ESTADO_VENTA: Record<EstadoVenta, string> = {
  PENDIENTE_PAGO: "bg-amber-50 text-amber-900",
  CONFIRMADA: "bg-emerald-50 text-emerald-800",
  ANULADA: "bg-slate-200 text-slate-700",
};
