import Link from "next/link";
import { Suspense } from "react";

import { EstadoSistema, EstadoSistemaCargando } from "@/components/EstadoSistema";

const modulos = [
  { nombre: "Tienda web", descripcion: "Catálogo, carrito y pedidos desde el teléfono.", sprint: "Sprint 5" },
  { nombre: "Punto de venta (POS)", descripcion: "Ventas en tienda, también sin internet.", sprint: "Sprints 4 y 7" },
  { nombre: "Panel administrativo", descripcion: "Inventario, reportes y auditoría.", sprint: "Sprint 6" },
];

export default function Inicio() {
  return (
    <main className="mx-auto w-full max-w-4xl flex-1 px-5 py-12 sm:py-16">
      <header>
        <p className="text-sm font-semibold uppercase tracking-wider text-teal-700">Proyecto de titulación</p>
        <h1 className="mt-2 text-3xl font-bold text-[#12304A] sm:text-4xl">NEXUS STOCK 360</h1>
        <p className="mt-3 max-w-2xl text-slate-600">
          Inventario omnicanal y punto de venta con continuidad operacional sin conexión.
        </p>
        <Link
          href="/ingresar"
          className="mt-6 inline-block rounded-lg bg-[#12304A] px-5 py-2.5 font-semibold text-white hover:bg-[#1b4467] focus:outline-none focus:ring-2 focus:ring-teal-600 focus:ring-offset-2"
        >
          Iniciar sesión
        </Link>
      </header>

      <section aria-labelledby="titulo-estado" className="mt-10">
        <h2 id="titulo-estado" className="mb-3 text-lg font-semibold text-[#12304A]">
          Estado del sistema
        </h2>
        <Suspense fallback={<EstadoSistemaCargando />}>
          <EstadoSistema />
        </Suspense>
      </section>

      <section aria-labelledby="titulo-modulos" className="mt-10">
        <h2 id="titulo-modulos" className="mb-3 text-lg font-semibold text-[#12304A]">
          Módulos
        </h2>
        <ul className="grid gap-4 sm:grid-cols-3">
          {modulos.map((modulo) => (
            <li key={modulo.nombre} className="rounded-xl border border-slate-200 bg-white p-5">
              <h3 className="font-semibold text-slate-800">{modulo.nombre}</h3>
              <p className="mt-1 text-sm text-slate-600">{modulo.descripcion}</p>
              <p className="mt-3 text-xs font-medium text-slate-500">En desarrollo · {modulo.sprint}</p>
            </li>
          ))}
        </ul>
      </section>
    </main>
  );
}
