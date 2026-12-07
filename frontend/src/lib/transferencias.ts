/** Tipos de la API de transferencias (ver TransferenciaDtos.java). */

import type { ProductoResumen, Ubicacion } from "./inventario";

export type EstadoTransferencia = "PREPARADA" | "ENVIADA" | "RECIBIDA" | "ANULADA";

export type LineaTransferencia = { producto: ProductoResumen; cantidad: number; numerosSerie: string[] };

export type Transferencia = {
  id: number;
  codigo: string;
  estado: EstadoTransferencia;
  origen: Ubicacion;
  destino: Ubicacion;
  creadaPor: string;
  creadaEn: string;
  recibidaEn: string | null;
  unidades: number;
  lineas: LineaTransferencia[];
};

export const NOMBRE_ESTADO: Record<EstadoTransferencia, string> = {
  PREPARADA: "Preparada",
  ENVIADA: "En tránsito",
  RECIBIDA: "Recibida",
  ANULADA: "Anulada",
};

export const COLOR_ESTADO: Record<EstadoTransferencia, string> = {
  PREPARADA: "bg-amber-50 text-amber-900",
  ENVIADA: "bg-sky-50 text-sky-900",
  RECIBIDA: "bg-emerald-50 text-emerald-800",
  ANULADA: "bg-slate-200 text-slate-700",
};
