import type { Metadata } from "next";

import { Inventario } from "@/components/inventario/Inventario";

export const metadata: Metadata = {
  title: "Inventario · NEXUS STOCK 360",
};

/** Inventario por ubicación (HU-03): saldos, recepciones, salidas, ajustes e historial. */
export default function PaginaInventario() {
  return <Inventario />;
}
