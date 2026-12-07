"use client";

import { useEffect, useState, type FormEvent } from "react";

import type { Pagina, Producto } from "@/lib/catalogo";
import type { Problema, Ubicacion, Unidad } from "@/lib/inventario";
import type { Transferencia } from "@/lib/transferencias";
import { useSesion } from "@/lib/sesion";

type Linea = { clave: number; productoId: string; cantidad: string; series: string[] };

type Props = {
  ubicaciones: Ubicacion[];
  onCreada: (transferencia: Transferencia) => void;
  onCancelar: () => void;
};

const control =
  "mt-1 block w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-base text-slate-900 focus:border-teal-600 focus:outline-none focus:ring-2 focus:ring-teal-600/30";

/** Prepara una transferencia: origen, destino y productos (cantidad o números de serie). */
export function FormularioTransferencia({ ubicaciones, onCreada, onCancelar }: Props) {
  const { fetchAutenticado } = useSesion();
  const bodega = ubicaciones.find((u) => u.tipo === "BODEGA");
  const tienda = ubicaciones.find((u) => u.tipo === "TIENDA");
  const [origenId, setOrigenId] = useState(bodega ? String(bodega.id) : "");
  const [destinoId, setDestinoId] = useState(tienda ? String(tienda.id) : "");
  const [productos, setProductos] = useState<Producto[]>([]);
  const [lineas, setLineas] = useState<Linea[]>([{ clave: 1, productoId: "", cantidad: "", series: [] }]);
  const [error, setError] = useState<string | null>(null);
  const [enviando, setEnviando] = useState(false);

  useEffect(() => {
    let vigente = true;
    fetchAutenticado("/api/productos?tamano=100")
      .then(async (respuesta) => {
        if (vigente && respuesta.ok) setProductos(((await respuesta.json()) as Pagina<Producto>).contenido);
      })
      .catch(() => vigente && setError("No hay conexión con el servidor."));
    return () => {
      vigente = false;
    };
  }, [fetchAutenticado]);

  function cambiarLinea(clave: number, cambio: Partial<Linea>) {
    setLineas((actuales) => actuales.map((l) => (l.clave === clave ? { ...l, ...cambio } : l)));
  }

  function agregarLinea() {
    setLineas((actuales) => [...actuales, { clave: Math.max(...actuales.map((l) => l.clave)) + 1, productoId: "", cantidad: "", series: [] }]);
  }

  function cambiarOrigen(valor: string) {
    setOrigenId(valor);
    // Las unidades elegidas pertenecían al origen anterior.
    setLineas((actuales) => actuales.map((l) => ({ ...l, series: [] })));
  }

  async function enviar(evento: FormEvent<HTMLFormElement>) {
    evento.preventDefault();
    const datos = {
      origenId: origenId ? Number(origenId) : null,
      destinoId: destinoId ? Number(destinoId) : null,
      lineas: lineas
        .filter((l) => l.productoId !== "")
        .map((l) => {
          const producto = productos.find((p) => String(p.id) === l.productoId);
          return producto?.serializado
            ? { productoId: Number(l.productoId), numerosSerie: l.series }
            : { productoId: Number(l.productoId), cantidad: Number(l.cantidad) || null };
        }),
    };
    setEnviando(true);
    setError(null);
    try {
      const respuesta = await fetchAutenticado("/api/transferencias", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(datos),
      });
      if (respuesta.ok) {
        onCreada((await respuesta.json()) as Transferencia);
        return;
      }
      const problema = (await respuesta.json().catch(() => ({}))) as Problema;
      setError(problema.errores ? Object.values(problema.errores).join(" ") : (problema.detail ?? "No se pudo preparar la transferencia."));
    } catch {
      setError("No hay conexión con el servidor.");
    } finally {
      setEnviando(false);
    }
  }

  const elegidos = new Set(lineas.map((l) => l.productoId));

  return (
    <form onSubmit={enviar} className="mt-4 rounded-xl border border-teal-200 bg-white p-5" aria-labelledby="titulo-transferencia">
      <h2 id="titulo-transferencia" className="text-lg font-semibold text-[#12304A]">Nueva transferencia</h2>
      <p className="mt-1 text-sm text-slate-600">Queda preparada: el stock se mueve recién al enviarla.</p>

      <div className="mt-4 grid gap-4 sm:grid-cols-2">
        <label className="text-sm font-medium text-slate-700">
          Desde
          <select value={origenId} onChange={(e) => cambiarOrigen(e.target.value)} required className={control}>
            {ubicaciones.map((u) => <option key={u.id} value={u.id}>{u.nombre}</option>)}
          </select>
        </label>
        <label className="text-sm font-medium text-slate-700">
          Hacia
          <select value={destinoId} onChange={(e) => setDestinoId(e.target.value)} required className={control}>
            {ubicaciones.map((u) => <option key={u.id} value={u.id}>{u.nombre}</option>)}
          </select>
        </label>
      </div>

      <fieldset className="mt-5">
        <legend className="text-sm font-medium text-slate-700">Productos</legend>
        <ul className="mt-2 space-y-3">
          {lineas.map((linea, indice) => {
            const producto = productos.find((p) => String(p.id) === linea.productoId);
            return (
              <li key={linea.clave} className="rounded-lg border border-slate-200 p-3">
                <div className="grid gap-3 sm:grid-cols-[1fr_9rem_auto] sm:items-end">
                  <label className="text-sm text-slate-700">
                    Producto {indice + 1}
                    <select value={linea.productoId} required={indice === 0}
                      onChange={(e) => cambiarLinea(linea.clave, { productoId: e.target.value, cantidad: "", series: [] })} className={control}>
                      <option value="">Elige un producto</option>
                      {productos.map((p) => (
                        <option key={p.id} value={p.id} disabled={p.id !== Number(linea.productoId) && elegidos.has(String(p.id))}>
                          {p.nombre} ({p.sku})
                        </option>
                      ))}
                    </select>
                  </label>
                  {producto && !producto.serializado && (
                    <label className="text-sm text-slate-700">
                      Cantidad
                      <input type="number" inputMode="numeric" min={1} step={1} required value={linea.cantidad}
                        onChange={(e) => cambiarLinea(linea.clave, { cantidad: e.target.value })} className={control} />
                    </label>
                  )}
                  {lineas.length > 1 && (
                    <button type="button" onClick={() => setLineas((actuales) => actuales.filter((l) => l.clave !== linea.clave))}
                      className="rounded-lg px-3 py-2 text-sm font-medium text-red-700 hover:bg-red-50" aria-label={`Quitar producto ${indice + 1}`}>
                      Quitar
                    </button>
                  )}
                </div>
                {producto?.serializado && origenId && (
                  <UnidadesDelOrigen productoId={producto.id} origenId={Number(origenId)} elegidas={linea.series}
                    onCambiar={(series) => cambiarLinea(linea.clave, { series })} />
                )}
              </li>
            );
          })}
        </ul>
        <button type="button" onClick={agregarLinea} className="mt-3 rounded-lg border border-dashed border-teal-600 px-3 py-2 text-sm font-medium text-teal-800 hover:bg-teal-50">
          + Agregar otro producto
        </button>
      </fieldset>

      {error && <p role="alert" className="mt-4 text-sm text-red-700">{error}</p>}

      <div className="mt-5 flex flex-wrap gap-3">
        <button type="submit" disabled={enviando}
          className="rounded-lg bg-[#12304A] px-4 py-2.5 font-semibold text-white hover:bg-[#1b4467] focus:outline-none focus:ring-2 focus:ring-teal-600 focus:ring-offset-2 disabled:opacity-60">
          {enviando ? "Preparando…" : "Preparar transferencia"}
        </button>
        <button type="button" onClick={onCancelar}
          className="rounded-lg border border-slate-300 bg-white px-4 py-2.5 font-medium text-slate-700 hover:bg-slate-50 focus:outline-none focus:ring-2 focus:ring-teal-600">
          Cancelar
        </button>
      </div>
    </form>
  );
}

/** Casillas con los números de serie disponibles de un producto en el origen. */
function UnidadesDelOrigen({ productoId, origenId, elegidas, onCambiar }: {
  productoId: number;
  origenId: number;
  elegidas: string[];
  onCambiar: (series: string[]) => void;
}) {
  const { fetchAutenticado } = useSesion();
  const [unidades, setUnidades] = useState<{ clave: string; lista: Unidad[] } | null>(null);
  const clave = `${productoId}-${origenId}`;

  useEffect(() => {
    let vigente = true;
    fetchAutenticado(`/api/inventario/unidades?${new URLSearchParams({ productoId: String(productoId), ubicacionId: String(origenId) })}`)
      .then(async (respuesta) => {
        if (vigente && respuesta.ok) setUnidades({ clave, lista: (await respuesta.json()) as Unidad[] });
      })
      .catch(() => undefined);
    return () => {
      vigente = false;
    };
  }, [fetchAutenticado, productoId, origenId, clave]);

  const lista = unidades?.clave === clave ? unidades.lista : null;
  if (!lista) return <p className="mt-2 text-sm text-slate-500">Cargando unidades…</p>;
  if (lista.length === 0) return <p className="mt-2 text-sm text-slate-500">No hay unidades disponibles en el origen.</p>;

  return (
    <div className="mt-2 flex flex-wrap gap-2" role="group" aria-label="Unidades que se transfieren">
      {lista.map((u) => {
        const marcada = elegidas.includes(u.numeroSerie);
        return (
          <label key={u.id} className={`flex cursor-pointer items-center gap-2 rounded-lg border px-3 py-1.5 font-mono text-sm ${marcada ? "border-teal-600 bg-teal-50" : "border-slate-300"}`}>
            <input type="checkbox" checked={marcada} className="h-4 w-4 accent-teal-700"
              onChange={() => onCambiar(marcada ? elegidas.filter((s) => s !== u.numeroSerie) : [...elegidas, u.numeroSerie])} />
            {u.numeroSerie}
          </label>
        );
      })}
    </div>
  );
}
