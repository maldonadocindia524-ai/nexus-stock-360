"use client";

import { useEffect, useState } from "react";

import { fechaHora, NOMBRE_MOVIMIENTO, sumaStock, type Movimiento, type Pagina, type Saldo } from "@/lib/inventario";
import { useSesion } from "@/lib/sesion";

const TAMANO_PAGINA = 10;

type Props = {
  /** Si se indica, muestra solo los movimientos de ese producto en esa ubicación. */
  saldo: Saldo | null;
  /** Cambia cada vez que se registra un movimiento, para volver a cargar. */
  version: number;
  onVerTodo: () => void;
};

/** Historial de movimientos, del más reciente al más antiguo. Los movimientos no se editan ni se borran. */
export function Historial({ saldo, version, onVerTodo }: Props) {
  const { fetchAutenticado } = useSesion();
  const [pagina, setPagina] = useState(0);
  const [resultado, setResultado] = useState<Pagina<Movimiento> | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let vigente = true;
    const parametros = new URLSearchParams({ pagina: String(pagina), tamano: String(TAMANO_PAGINA) });
    if (saldo) {
      parametros.set("productoId", String(saldo.producto.id));
      parametros.set("ubicacionId", String(saldo.ubicacion.id));
    }
    fetchAutenticado(`/api/inventario/movimientos?${parametros}`)
      .then(async (respuesta) => {
        if (!vigente) return;
        if (respuesta.ok) {
          setResultado((await respuesta.json()) as Pagina<Movimiento>);
          setError(null);
        } else {
          setError("No se pudo cargar el historial.");
        }
      })
      .catch(() => vigente && setError("No hay conexión con el servidor."));
    return () => {
      vigente = false;
    };
  }, [fetchAutenticado, saldo, pagina, version]);

  return (
    <section aria-labelledby="titulo-historial" className="mt-10">
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <h2 id="titulo-historial" className="text-lg font-semibold text-[#12304A]">
          Historial de movimientos
          {saldo && <span className="font-normal text-slate-600"> · {saldo.producto.nombre} en {saldo.ubicacion.nombre}</span>}
        </h2>
        {saldo && (
          <button type="button" onClick={onVerTodo} className="text-sm font-medium text-teal-700 hover:underline">
            Ver todos los movimientos
          </button>
        )}
      </div>

      {error && <p role="alert" className="mt-2 text-sm text-red-700">{error}</p>}

      {/* Teléfono: lista compacta. */}
      <ul aria-label="Movimientos de inventario" className="mt-3 divide-y divide-slate-100 rounded-xl border border-slate-200 bg-white sm:hidden">
        {resultado?.contenido.map((m) => (
          <li key={m.id} className="flex items-start justify-between gap-3 p-3 text-sm">
            <div>
              <p className="font-medium text-slate-900">{NOMBRE_MOVIMIENTO[m.tipo] ?? m.tipo} · {m.producto}</p>
              <p className="mt-0.5 text-xs text-slate-600">
                {fechaHora(m.fecha)} · {m.ubicacion} · {m.usuario}
                {m.numeroSerie && <> · N.º {m.numeroSerie}</>}
              </p>
              {(m.motivo ?? m.referencia) && <p className="mt-0.5 text-xs text-slate-600">{m.motivo ?? m.referencia}</p>}
            </div>
            <span className={`font-semibold tabular-nums ${sumaStock(m.tipo) ? "text-emerald-700" : "text-red-700"}`}>
              {sumaStock(m.tipo) ? "+" : "−"}{m.cantidad}
            </span>
          </li>
        ))}
        {resultado && resultado.contenido.length === 0 && <li className="p-4 text-center text-slate-500">Sin movimientos.</li>}
      </ul>

      <div className="mt-3 hidden overflow-x-auto rounded-xl border border-slate-200 bg-white sm:block">
        <table className="w-full min-w-[760px] text-left text-sm">
          <caption className="sr-only">Movimientos de inventario</caption>
          <thead className="bg-slate-50 text-slate-600">
            <tr>
              <th scope="col" className="px-4 py-2 font-medium">Fecha</th>
              <th scope="col" className="px-4 py-2 font-medium">Tipo</th>
              <th scope="col" className="px-4 py-2 font-medium">Producto</th>
              <th scope="col" className="px-4 py-2 font-medium">Ubicación</th>
              <th scope="col" className="px-4 py-2 text-right font-medium">Cantidad</th>
              <th scope="col" className="px-4 py-2 font-medium">Motivo o referencia</th>
              <th scope="col" className="px-4 py-2 font-medium">Responsable</th>
            </tr>
          </thead>
          <tbody>
            {resultado?.contenido.map((m) => (
              <tr key={m.id} className="border-t border-slate-100">
                <td className="whitespace-nowrap px-4 py-2 tabular-nums text-slate-600">{fechaHora(m.fecha)}</td>
                <td className="px-4 py-2">{NOMBRE_MOVIMIENTO[m.tipo] ?? m.tipo}</td>
                <td className="px-4 py-2">
                  {m.producto}
                  {m.numeroSerie && <span className="ml-2 font-mono text-xs text-indigo-800">N.º {m.numeroSerie}</span>}
                </td>
                <td className="px-4 py-2">{m.ubicacion}</td>
                <td className={`px-4 py-2 text-right font-medium tabular-nums ${sumaStock(m.tipo) ? "text-emerald-700" : "text-red-700"}`}>
                  {sumaStock(m.tipo) ? "+" : "−"}{m.cantidad}
                </td>
                <td className="px-4 py-2 text-slate-700">{m.motivo ?? m.referencia ?? "—"}</td>
                <td className="px-4 py-2 text-slate-700">{m.usuario}</td>
              </tr>
            ))}
            {resultado && resultado.contenido.length === 0 && (
              <tr><td colSpan={7} className="px-4 py-6 text-center text-slate-500">Sin movimientos.</td></tr>
            )}
            {!resultado && !error && (
              <tr><td colSpan={7} className="px-4 py-6 text-center text-slate-500">Cargando historial…</td></tr>
            )}
          </tbody>
        </table>
      </div>

      {resultado && resultado.totalPaginas > 1 && (
        <nav aria-label="Páginas del historial" className="mt-3 flex items-center justify-between text-sm text-slate-700">
          <button type="button" disabled={resultado.pagina === 0} onClick={() => setPagina(resultado.pagina - 1)}
            className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 disabled:opacity-40">
            Más recientes
          </button>
          <span>Página {resultado.pagina + 1} de {resultado.totalPaginas}</span>
          <button type="button" disabled={resultado.pagina + 1 >= resultado.totalPaginas} onClick={() => setPagina(resultado.pagina + 1)}
            className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 disabled:opacity-40">
            Más antiguos
          </button>
        </nav>
      )}
    </section>
  );
}
