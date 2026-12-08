import type { Metadata } from "next";

import { MisPedidos } from "@/components/pedidos/MisPedidos";

export const metadata: Metadata = {
  title: "Mis pedidos · NEXUS STOCK 360",
};

/** Pedidos del cliente con su reserva de stock (HU-05). */
export default function PaginaPedidos() {
  return <MisPedidos />;
}
