"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState } from "react";

import type { Pagina, Saldo, Ubicacion } from "@/lib/inventario";
import { useSesion } from "@/lib/sesion";

import { FormularioMovimiento } from "./FormularioMovimiento";
import { Historial } from "./Historial";

const TAMANO_PAGINA = 20;

type Filtros = { texto: string; ubicacionId: string; pagina: number };
type Registro = { inicial: { productoId: number; ubicacionId: number } | null; version: number } | null;

/**
 * Inventario por ubicación (HU-03). Todo el personal consulta el stock y el historial;
 * bodega, supervisión y administración registran movimientos; solo supervisión y
 * administración ajustan.
 */
export function Inventario() {
  const { sesion, fetchAutenticado } = useSesion();
  const router = useRouter();
  const rol = sesion.estado === "autenticado" ? sesion.usuario.rol : null;
  const esCliente = rol === "CLIENTE";
  const puedeOperar = rol === "ADMINISTRADOR" || rol === "SUPERVISOR" || rol === "BODEGUERO";
  const puedeAjustar = rol === "ADMINISTRADOR" || rol === "SUPERVISOR";

  const [filtros, setFiltros] = useState<Filtros>({ texto: "", ubicacionId: "", pagina: 0 });
  const [textoBuscado, setTextoBuscado] = useState("");
  const [resultado, setResultado] = useState<Pagina<Saldo> | null>(null);
  const [ubicaciones, setUbicaciones] = useState<Ubicacion[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [aviso, setAviso] = useState<string | null>(null);
  const [registro, setRegistro] = useState<Registro>(null);
  const [historialDe, setHistorialDe] = useState<Saldo | null>(null);
  const [recargas, setRecargas] = useState(0);

  useEffect(() => {
    if (sesion.estado === "anonimo") router.replace("/ingresar");
  }, [sesion.estado, router]);

  useEffect(() => {
    const espera = setTimeout(() => setTextoBuscado(filtros.texto.trim()), 300);
    return () => clearTimeout(espera);
  }, [filtros.texto]);

  useEffect(() => {
    if (sesion.estado !== "autenticado" || esCliente) return;
    let vigente = true;
    fetchAutenticado("/api/ubicaciones")
      .then(async (respuesta) => {
        if (vigente && respuesta.ok) setUbicaciones((await respuesta.json()) as Ubicacion[]);
      })
      .catch(() => vigente && setError("No hay conexión con el servidor."));
    return () => {
      vigente = false;
    };
  }, [sesion.estado, esCliente, fetchAutenticado]);

  useEffect(() => {
    if (sesion.estado !== "autenticado" || esCliente) return;
    let vigente = true;
    const parametros = new URLSearchParams({ pagina: String(filtros.pagina), tamano: String(TAMANO_PAGINA) });
    if (textoBuscado) parametros.set("texto", textoBuscado);
    if (filtros.ubicacionId) parametros.set("ubicacionId", filtros.ubicacionId);
    fetchAutenticado(`/api/inventario?${parametros}`)
      .then(async (respuesta) => {
        if (!vigente) return;
        if (respuesta.ok) {
          setResultado((await respuesta.json()) as Pagina<Saldo>);
          setError(null);
        } else {
          setError("No se pudo cargar el inventario.");
        }
      })
      .catch(() => vigente && setError("No hay conexión con el servidor."));
    return () => {
      vigente = false;
    };
  }, [sesion.estado, esCliente, fetchAutenticado, textoBuscado, filtros.ubicacionId, filtros.pagina, recargas]);

  function cambiarFiltro<K extends keyof Filtros>(campo: K, valor: Filtros[K]) {
    setFiltros((actuales) => ({ ...actuales, [campo]: valor, pagina: campo === "pagina" ? (valor as number) : 0 }));
  }

  function abrirRegistro(inicial: { productoId: number; ubicacionId: number } | null) {
    setAviso(null);
    setRegistro((actual) => ({ inicial, version: (actual?.version ?? 0) + 1 }));
  }

  function alRegistrar(saldo: Saldo, mensaje: string) {
    setRegistro(null);
    setAviso(mensaje);
    setHistorialDe(saldo);
    setRecargas((n) => n + 1);
  }

  if (sesion.estado !== "autenticado") {
    return <main className="flex flex-1 items-center justify-center p-8 text-slate-500" aria-busy="true">Cargando…</main>;
  }

  if (esCliente) {
    return (
      <main className="mx-auto w-full max-w-4xl flex-1 px-5 py-10">
        <p className="text-slate-700">La disponibilidad para clientes estará en la tienda web (Sprint 5).</p>
        <Link href="/panel" className="mt-4 inline-block text-teal-700 underline">Volver al panel</Link>
      </main>
    );
  }

  const control =
    "rounded-lg border border-slate-300 bg-white px-3 py-2 text-base text-slate-900 focus:border-teal-600 focus:outline-none focus:ring-2 focus:ring-teal-600/30";
  const columnas = puedeOperar ? 9 : 8;

  return (
    <main className="mx-auto w-full max-w-6xl flex-1 px-5 py-8 sm:py-12">
      <Link href="/panel" className="text-sm font-medium text-teal-700 hover:underline">← Volver al panel</Link>
      <header className="mt-2 flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-[#12304A] sm:text-3xl">Inventario</h1>
          <p className="mt-1 text-slate-600">
            {puedeOperar ? "Stock por ubicación, recepciones, salidas y ajustes con su historial." : "Stock disponible por ubicación."}
          </p>
        </div>
        {puedeOperar && !registro && (
          <button type="button" onClick={() => abrirRegistro(null)}
            className="rounded-lg bg-[#12304A] px-4 py-2.5 font-semibold text-white hover:bg-[#1b4467] focus:outline-none focus:ring-2 focus:ring-teal-600 focus:ring-offset-2">
            Registrar movimiento
          </button>
        )}
      </header>

      <p role="status" aria-live="polite" className="mt-4 min-h-5 text-sm text-emerald-700">{aviso}</p>

      {puedeOperar && registro && (
        <FormularioMovimiento
          key={registro.version}
          ubicaciones={ubicaciones}
          puedeAjustar={puedeAjustar}
          inicial={registro.inicial}
          onRegistrado={alRegistrar}
          onCancelar={() => setRegistro(null)}
        />
      )}

      <section aria-label="Filtros" className="mt-4 grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
        <label className="flex flex-col text-sm font-medium text-slate-700">
          Buscar
          <input type="search" value={filtros.texto} onChange={(e) => cambiarFiltro("texto", e.target.value)}
            placeholder="Nombre o SKU" className={`mt-1 ${control}`} />
        </label>
        <label className="flex flex-col text-sm font-medium text-slate-700">
          Ubicación
          <select value={filtros.ubicacionId} onChange={(e) => cambiarFiltro("ubicacionId", e.target.value)} className={`mt-1 ${control}`}>
            <option value="">Todas</option>
            {ubicaciones.map((u) => <option key={u.id} value={u.id}>{u.nombre}</option>)}
          </select>
        </label>
      </section>

      {error && <p role="alert" className="mt-4 text-sm text-red-700">{error}</p>}

      {/* Teléfono: una tarjeta por saldo, con el disponible a la vista. */}
      <ul aria-label="Stock por producto y ubicación" className="mt-4 space-y-3 sm:hidden">
        {resultado?.contenido.map((s) => (
          <li key={s.id} className={`rounded-xl border bg-white p-4 ${historialDe?.id === s.id ? "border-teal-400" : "border-slate-200"}`}>
            <div className="flex items-start justify-between gap-3">
              <div>
                <p className="font-medium text-slate-900">{s.producto.nombre}</p>
                <p className="mt-0.5 font-mono text-xs text-slate-500">
                  {s.producto.sku} · {s.ubicacion.nombre}{s.producto.serializado ? " · N.º de serie" : ""}
                </p>
              </div>
              <p className="text-right">
                <span className={`block text-2xl font-bold tabular-nums ${s.disponible === 0 ? "text-red-700" : "text-slate-900"}`}>{s.disponible}</span>
                <span className="text-xs text-slate-500">disponible</span>
              </p>
            </div>
            <p className="mt-2 text-xs text-slate-600">
              Físico {s.fisica} · Reservado {s.reservada} · Cupo offline {s.asignadaOffline}
              {s.enTransito > 0 && <span className="font-medium text-sky-800"> · En camino {s.enTransito}</span>}
            </p>
            {puedeOperar && (
              <div className="mt-3 flex gap-2">
                <button type="button" onClick={() => abrirRegistro({ productoId: s.producto.id, ubicacionId: s.ubicacion.id })}
                  className="flex-1 rounded-lg border border-teal-600 px-3 py-2 text-sm font-medium text-teal-800">
                  Registrar
                </button>
                <button type="button" onClick={() => setHistorialDe(s)}
                  className="flex-1 rounded-lg border border-slate-300 px-3 py-2 text-sm font-medium text-slate-700">
                  Historial
                </button>
              </div>
            )}
          </li>
        ))}
        {resultado && resultado.contenido.length === 0 && <li className="py-6 text-center text-slate-500">No hay stock con esos filtros.</li>}
        {!resultado && !error && <li className="py-6 text-center text-slate-500">Cargando inventario…</li>}
      </ul>

      <div className="mt-4 hidden overflow-x-auto rounded-xl border border-slate-200 bg-white sm:block">
        <table className="w-full min-w-[820px] text-left text-sm">
          <caption className="sr-only">Stock por producto y ubicación</caption>
          <thead className="bg-slate-50 text-slate-600">
            <tr>
              <th scope="col" className="px-4 py-2 font-medium">SKU</th>
              <th scope="col" className="px-4 py-2 font-medium">Producto</th>
              <th scope="col" className="px-4 py-2 font-medium">Ubicación</th>
              <th scope="col" className="px-4 py-2 text-right font-medium">Físico</th>
              <th scope="col" className="px-4 py-2 text-right font-medium">Reservado</th>
              <th scope="col" className="px-4 py-2 text-right font-medium">Cupo offline</th>
              <th scope="col" className="px-4 py-2 text-right font-medium">Disponible</th>
              <th scope="col" className="px-4 py-2 text-right font-medium">En camino</th>
              {puedeOperar && <th scope="col" className="px-4 py-2 font-medium"><span className="sr-only">Acciones</span></th>}
            </tr>
          </thead>
          <tbody>
            {resultado?.contenido.map((s) => (
              <tr key={s.id} className={`border-t border-slate-100 ${historialDe?.id === s.id ? "bg-teal-50/60" : ""}`}>
                <td className="px-4 py-2 font-mono text-xs">{s.producto.sku}</td>
                <td className="px-4 py-2">
                  {s.producto.nombre}
                  {s.producto.serializado && <span className="ml-2 rounded bg-indigo-50 px-1.5 py-0.5 text-xs text-indigo-800">N.º de serie</span>}
                  {!s.producto.activo && <span className="ml-2 rounded bg-slate-200 px-1.5 py-0.5 text-xs text-slate-700">Desactivado</span>}
                </td>
                <td className="px-4 py-2">{s.ubicacion.nombre}</td>
                <td className="px-4 py-2 text-right tabular-nums">{s.fisica}</td>
                <td className="px-4 py-2 text-right tabular-nums text-slate-600">{s.reservada}</td>
                <td className="px-4 py-2 text-right tabular-nums text-slate-600">{s.asignadaOffline}</td>
                <td className="px-4 py-2 text-right font-semibold tabular-nums">
                  <span className={s.disponible === 0 ? "text-red-700" : "text-slate-900"}>{s.disponible}</span>
                </td>
                <td className={`px-4 py-2 text-right tabular-nums ${s.enTransito > 0 ? "font-medium text-sky-800" : "text-slate-400"}`}>{s.enTransito}</td>
                {puedeOperar && (
                  <td className="whitespace-nowrap px-4 py-2 text-right">
                    <button type="button" onClick={() => abrirRegistro({ productoId: s.producto.id, ubicacionId: s.ubicacion.id })}
                      className="rounded px-2 py-1 font-medium text-teal-700 hover:bg-teal-50 focus:outline-none focus:ring-2 focus:ring-teal-600"
                      aria-label={`Registrar movimiento de ${s.producto.nombre} en ${s.ubicacion.nombre}`}>
                      Registrar
                    </button>
                    <button type="button" onClick={() => setHistorialDe(s)}
                      className="ml-1 rounded px-2 py-1 font-medium text-slate-700 hover:bg-slate-100 focus:outline-none focus:ring-2 focus:ring-teal-600"
                      aria-label={`Ver historial de ${s.producto.nombre} en ${s.ubicacion.nombre}`}>
                      Historial
                    </button>
                  </td>
                )}
              </tr>
            ))}
            {resultado && resultado.contenido.length === 0 && (
              <tr><td colSpan={columnas} className="px-4 py-6 text-center text-slate-500">No hay stock con esos filtros.</td></tr>
            )}
            {!resultado && !error && (
              <tr><td colSpan={columnas} className="px-4 py-6 text-center text-slate-500">Cargando inventario…</td></tr>
            )}
          </tbody>
        </table>
      </div>

      {resultado && resultado.totalPaginas > 1 ? (
        <nav aria-label="Páginas" className="mt-4 flex items-center justify-between text-sm text-slate-700">
          <button type="button" disabled={resultado.pagina === 0} onClick={() => cambiarFiltro("pagina", resultado.pagina - 1)}
            className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 disabled:opacity-40">
            Anterior
          </button>
          <span>Página {resultado.pagina + 1} de {resultado.totalPaginas} · {resultado.totalElementos} saldos</span>
          <button type="button" disabled={resultado.pagina + 1 >= resultado.totalPaginas} onClick={() => cambiarFiltro("pagina", resultado.pagina + 1)}
            className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 disabled:opacity-40">
            Siguiente
          </button>
        </nav>
      ) : (
        resultado && <p className="mt-3 text-sm text-slate-500">{resultado.totalElementos} saldos</p>
      )}

      <Historial key={historialDe?.id ?? "todos"} saldo={historialDe} version={recargas} onVerTodo={() => setHistorialDe(null)} />
    </main>
  );
}
