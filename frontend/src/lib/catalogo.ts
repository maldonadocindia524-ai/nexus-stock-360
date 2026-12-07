/** Tipos de la API del catálogo (ver CatalogoDtos.java). */

export type Opcion = { id: number; nombre: string };

export type Producto = {
  id: number;
  sku: string;
  nombre: string;
  categoria: Opcion;
  marca: Opcion;
  precio: number;
  serializado: boolean;
  activo: boolean;
};

export type Pagina<T> = {
  contenido: T[];
  pagina: number;
  tamano: number;
  totalElementos: number;
  totalPaginas: number;
};

export type DatosProducto = {
  sku: string;
  nombre: string;
  categoriaId: number;
  marcaId: number;
  precio: number;
  serializado?: boolean;
};

/** Error RFC 9457 de la API; `errores` trae el mensaje de cada campo inválido. */
export type Problema = { title?: string; detail?: string; errores?: Record<string, string> };

const formatoPesos = new Intl.NumberFormat("es-CL", { style: "currency", currency: "CLP", maximumFractionDigits: 0 });

export function pesos(valor: number): string {
  return formatoPesos.format(valor);
}
