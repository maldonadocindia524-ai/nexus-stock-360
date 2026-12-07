import type { Metadata } from "next";
import Link from "next/link";

import { FormularioIngreso } from "@/components/FormularioIngreso";

export const metadata: Metadata = {
  title: "Iniciar sesión · NEXUS STOCK 360",
};

/** Pantalla de inicio de sesión (HU-01). */
export default function Ingresar() {
  return (
    <main className="flex flex-1 items-center justify-center px-5 py-12">
      <div className="w-full max-w-sm">
        <Link href="/" className="text-sm font-semibold uppercase tracking-wider text-teal-700 hover:underline">
          NEXUS STOCK 360
        </Link>
        <h1 className="mt-2 text-2xl font-bold text-[#12304A]">Iniciar sesión</h1>
        <p className="mt-1 text-sm text-slate-600">Ingresa con tu cuenta para acceder a tus funciones.</p>

        <FormularioIngreso />

        {process.env.NODE_ENV !== "production" && (
          <aside className="mt-6 rounded-lg border border-amber-200 bg-amber-50 p-4 text-xs text-amber-900">
            <p className="font-semibold">Cuentas de demostración (solo en desarrollo)</p>
            <p className="mt-1">
              admin@, supervisor@, vendedor@, bodega@ y cliente@nexusstock.test · contraseña{" "}
              <code className="font-mono">Nexus2026!</code>
            </p>
          </aside>
        )}
      </div>
    </main>
  );
}
