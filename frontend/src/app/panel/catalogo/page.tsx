import type { Metadata } from "next";

import { Catalogo } from "@/components/catalogo/Catalogo";

export const metadata: Metadata = {
  title: "Catálogo · NEXUS STOCK 360",
};

/** Catálogo de productos (HU-02): administración lo gestiona; el resto del personal lo consulta. */
export default function PaginaCatalogo() {
  return <Catalogo />;
}
