"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState } from "react";

import { NOMBRE_ROL, useSesion, type Rol, type Usuario } from "@/lib/sesion";

type Modulo = { nombre: string; descripcion: string; sprint: string; href?: string };

const CATALOGO_CONSULTA: Modulo = { nombre: "Catálogo", descripcion: "Consulta de productos, categorías y marcas.", sprint: "Sprint 2", href: "/panel/catalogo" };

/**
 * Funciones disponibles para cada rol (informe, sección 7). Se muestran como
 * "en desarrollo" hasta que su sprint las construya.
 */
const MODULOS_POR_ROL: Record<Rol, Modulo[]> = {
  ADMINISTRADOR: [
    { nombre: "Catálogo", descripcion: "Crea, edita y desactiva productos, categorías y marcas.", sprint: "Sprint 2", href: "/panel/catalogo" },
    { nombre: "Inventario", descripcion: "Stock por ubicación, recepciones, salidas y ajustes.", sprint: "Sprint 3", href: "/panel/inventario" },
    { nombre: "Transferencias", descripcion: "Prepara, envía y recibe reposición entre bodega y tienda.", sprint: "Sprint 3", href: "/panel/transferencias" },
    { nombre: "Punto de venta", descripcion: "Ventas en el mesón con pago simulado y comprobante interno.", sprint: "Sprint 4", href: "/panel/pos" },
    { nombre: "Reportes", descripcion: "Ventas del día y stock por ubicación.", sprint: "Sprint 4" },
    { nombre: "Auditoría", descripcion: "Operaciones críticas y diferencias.", sprint: "Sprint 6" },
    { nombre: "Cupos offline", descripcion: "Contingencia por dispositivo y producto.", sprint: "Sprint 7" },
  ],
  SUPERVISOR: [
    CATALOGO_CONSULTA,
    { nombre: "Inventario", descripcion: "Stock por ubicación, ajustes e historial de movimientos.", sprint: "Sprint 3", href: "/panel/inventario" },
    { nombre: "Transferencias", descripcion: "Prepara, envía y recibe reposición entre bodega y tienda.", sprint: "Sprint 3", href: "/panel/transferencias" },
    { nombre: "Punto de venta", descripcion: "Ventas en el mesón con pago simulado y comprobante interno.", sprint: "Sprint 4", href: "/panel/pos" },
    { nombre: "Reportes", descripcion: "Ventas e inventario.", sprint: "Sprint 4" },
    { nombre: "Auditoría", descripcion: "Operaciones críticas y diferencias.", sprint: "Sprint 6" },
    { nombre: "Conflictos de sincronización", descripcion: "Revisión y cierre de contingencia.", sprint: "Sprint 9" },
  ],
  VENDEDOR: [
    CATALOGO_CONSULTA,
    { nombre: "Punto de venta", descripcion: "Ventas en el mesón con pago simulado y comprobante interno.", sprint: "Sprint 4", href: "/panel/pos" },
    { nombre: "Consulta de stock", descripcion: "Disponibilidad por ubicación.", sprint: "Sprint 3", href: "/panel/inventario" },
    { nombre: "Recepción de transferencias", descripcion: "Confirma la mercadería que llega a la tienda.", sprint: "Sprint 3", href: "/panel/transferencias" },
  ],
  BODEGUERO: [
    CATALOGO_CONSULTA,
    { nombre: "Inventario", descripcion: "Recepciones y salidas con motivo; stock por ubicación.", sprint: "Sprint 3", href: "/panel/inventario" },
    { nombre: "Transferencias", descripcion: "Prepara y envía reposición de bodega a tienda.", sprint: "Sprint 3", href: "/panel/transferencias" },
  ],
  CLIENTE: [
    { nombre: "Tienda web", descripcion: "Catálogo, carrito y compra.", sprint: "Sprint 5" },
    { nombre: "Mis pedidos", descripcion: "Tus compras y el tiempo que queda de cada reserva.", sprint: "Sprint 3", href: "/panel/pedidos" },
  ],
};

export function Panel() {
  const { sesion, cerrarSesion } = useSesion();
  const router = useRouter();

  // Sin sesión no se puede ver el panel.
  useEffect(() => {
    if (sesion.estado === "anonimo") router.replace("/ingresar");
  }, [sesion.estado, router]);

  if (sesion.estado !== "autenticado") {
    return (
      <main className="flex flex-1 items-center justify-center p-8 text-slate-500" aria-busy="true">
        Cargando…
      </main>
    );
  }

  const { usuario } = sesion;

  async function salir() {
    await cerrarSesion();
    router.replace("/ingresar");
  }

  return (
    <main className="mx-auto w-full max-w-4xl flex-1 px-5 py-10 sm:py-14">
      <header className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <p className="text-sm font-semibold uppercase tracking-wider text-teal-700">NEXUS STOCK 360</p>
          <h1 className="mt-1 text-2xl font-bold text-[#12304A] sm:text-3xl">Hola, {usuario.nombre}</h1>
          <p className="mt-1 text-slate-600">
            {usuario.email} ·{" "}
            <span className="rounded-full bg-teal-50 px-2 py-0.5 text-sm font-medium text-teal-800">
              {NOMBRE_ROL[usuario.rol]}
            </span>
          </p>
        </div>
        <button
          type="button"
          onClick={salir}
          className="rounded-lg border border-slate-300 bg-white px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-100 focus:outline-none focus:ring-2 focus:ring-teal-600"
        >
          Cerrar sesión
        </button>
      </header>

      <section aria-labelledby="titulo-funciones" className="mt-10">
        <h2 id="titulo-funciones" className="mb-3 text-lg font-semibold text-[#12304A]">
          Tus funciones
        </h2>
        <ul className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
          {MODULOS_POR_ROL[usuario.rol].map((modulo) => (
            <li key={modulo.nombre}>
              {modulo.href ? (
                <Link
                  href={modulo.href}
                  className="block h-full rounded-xl border border-teal-300 bg-white p-5 hover:border-teal-600 hover:shadow-sm focus:outline-none focus:ring-2 focus:ring-teal-600"
                >
                  <h3 className="font-semibold text-teal-800">{modulo.nombre} →</h3>
                  <p className="mt-1 text-sm text-slate-600">{modulo.descripcion}</p>
                  <p className="mt-3 text-xs font-medium text-emerald-700">Disponible · {modulo.sprint}</p>
                </Link>
              ) : (
                <div className="h-full rounded-xl border border-slate-200 bg-white p-5">
                  <h3 className="font-semibold text-slate-800">{modulo.nombre}</h3>
                  <p className="mt-1 text-sm text-slate-600">{modulo.descripcion}</p>
                  <p className="mt-3 text-xs font-medium text-slate-500">En desarrollo · {modulo.sprint}</p>
                </div>
              )}
            </li>
          ))}
        </ul>
      </section>

      {usuario.rol === "ADMINISTRADOR" && <ListaUsuarios />}
    </main>
  );
}

/** Solo administración: cuentas del sistema (consulta GET /api/usuarios, protegida por rol). */
function ListaUsuarios() {
  const { fetchAutenticado } = useSesion();
  const [usuarios, setUsuarios] = useState<Usuario[] | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let vigente = true;
    fetchAutenticado("/api/usuarios")
      .then(async (respuesta) => {
        if (!vigente) return;
        if (respuesta.ok) setUsuarios((await respuesta.json()) as Usuario[]);
        else setError("No se pudieron cargar las cuentas.");
      })
      .catch(() => vigente && setError("No hay conexión con el servidor."));
    return () => {
      vigente = false;
    };
  }, [fetchAutenticado]);

  return (
    <section aria-labelledby="titulo-usuarios" className="mt-10">
      <h2 id="titulo-usuarios" className="mb-3 text-lg font-semibold text-[#12304A]">
        Cuentas del sistema
      </h2>
      {error && <p className="text-sm text-red-700">{error}</p>}
      {!usuarios && !error && <p className="text-sm text-slate-500">Cargando cuentas…</p>}
      {usuarios && (
        <div className="overflow-x-auto rounded-xl border border-slate-200 bg-white">
          <table className="w-full text-left text-sm">
            <thead className="bg-slate-50 text-slate-600">
              <tr>
                <th scope="col" className="px-4 py-2 font-medium">Nombre</th>
                <th scope="col" className="px-4 py-2 font-medium">Email</th>
                <th scope="col" className="px-4 py-2 font-medium">Rol</th>
              </tr>
            </thead>
            <tbody>
              {usuarios.map((cuenta) => (
                <tr key={cuenta.id} className="border-t border-slate-100">
                  <td className="px-4 py-2">{cuenta.nombre}</td>
                  <td className="px-4 py-2 break-all">{cuenta.email}</td>
                  <td className="px-4 py-2">{NOMBRE_ROL[cuenta.rol] ?? cuenta.rol}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}
