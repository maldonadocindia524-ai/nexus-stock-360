import type { Metadata } from "next";

import { Panel } from "@/components/Panel";

export const metadata: Metadata = {
  title: "Panel · NEXUS STOCK 360",
};

/** Página de inicio después de iniciar sesión: muestra lo que permite el rol del usuario. */
export default function PaginaPanel() {
  return <Panel />;
}
