import type { Metadata } from "next";

import { PuntoDeVenta } from "@/components/pos/PuntoDeVenta";

export const metadata: Metadata = {
  title: "Punto de venta · NEXUS STOCK 360",
};

/** Venta presencial en el mesón con comprobante interno (HU-09). */
export default function PaginaPuntoDeVenta() {
  return <PuntoDeVenta />;
}
