import type { Metadata } from "next";

import { Transferencias } from "@/components/transferencias/Transferencias";

export const metadata: Metadata = {
  title: "Transferencias · NEXUS STOCK 360",
};

/** Transferencias entre bodega y tienda (HU-04): preparar, enviar, recibir y anular. */
export default function PaginaTransferencias() {
  return <Transferencias />;
}
