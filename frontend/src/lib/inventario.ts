/** Tipos de la API de inventario (ver InventarioDtos.java). */

export type { Pagina, Problema } from "./catalogo";

export type Ubicacion = { id: number; nombre: string; tipo: "TIENDA" | "BODEGA" };

export type ProductoResumen = { id: number; sku: string; nombre: string; serializado: boolean; activo: boolean };

/** Saldo de un producto en una ubicación. disponible = física − reservada − asignada a cupos offline. */
export type Saldo = {
  id: number;
  producto: ProductoResumen;
  ubicacion: Ubicacion;
  fisica: number;
  reservada: number;
  asignadaOffline: number;
  disponible: number;
  /** Unidades enviadas hacia esta ubicación que aún no se reciben (HU-04). */
  enTransito: number;
};

export type Unidad = { id: number; numeroSerie: string; estado: string };

export type Movimiento = {
  id: number;
  fecha: string;
  tipo: string;
  productoId: number;
  sku: string;
  producto: string;
  ubicacionId: number;
  ubicacion: string;
  numeroSerie: string | null;
  cantidad: number;
  motivo: string | null;
  referencia: string | null;
  usuario: string;
};

/** Movimientos que se registran a mano (HU-03). */
export type TipoMovimiento = "ENTRADA" | "SALIDA" | "AJUSTE_POSITIVO" | "AJUSTE_NEGATIVO";

export const NOMBRE_MOVIMIENTO: Record<string, string> = {
  ENTRADA: "Recepción",
  SALIDA: "Salida",
  AJUSTE_POSITIVO: "Ajuste positivo",
  AJUSTE_NEGATIVO: "Ajuste negativo",
  TRANSFERENCIA_SALIDA: "Transferencia enviada",
  TRANSFERENCIA_ENTRADA: "Transferencia recibida",
  VENTA: "Venta",
  DEVOLUCION: "Devolución",
};

const TIPOS_QUE_SUMAN = new Set(["ENTRADA", "AJUSTE_POSITIVO", "TRANSFERENCIA_ENTRADA", "DEVOLUCION"]);

export function sumaStock(tipo: string): boolean {
  return TIPOS_QUE_SUMAN.has(tipo);
}

const formatoFecha = new Intl.DateTimeFormat("es-CL", {
  dateStyle: "short",
  timeStyle: "short",
  timeZone: "America/Santiago",
});

export function fechaHora(iso: string): string {
  return formatoFecha.format(new Date(iso));
}
