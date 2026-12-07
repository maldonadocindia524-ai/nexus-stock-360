"use client";

import { useEffect, useState, type FormEvent, type ReactNode } from "react";

import type { Pagina, Producto } from "@/lib/catalogo";
import type { Problema, Saldo, TipoMovimiento, Ubicacion, Unidad } from "@/lib/inventario";
import { useSesion } from "@/lib/sesion";

type Props = {
  ubicaciones: Ubicacion[];
  puedeAjustar: boolean;
  /** Producto y ubicación ya elegidos desde la tabla de stock (opcional). */
  inicial: { productoId: number; ubicacionId: number } | null;
  onRegistrado: (saldo: Saldo, mensaje: string) => void;
  onCancelar: () => void;
};

const TIPOS: { valor: TipoMovimiento; etiqueta: string; ayuda: string; soloAjuste?: boolean }[] = [
  { valor: "ENTRADA", etiqueta: "Recepción", ayuda: "Llega mercadería: suma stock." },
  { valor: "SALIDA", etiqueta: "Salida", ayuda: "Devolución a proveedor, merma o uso interno: resta stock." },
  { valor: "AJUSTE_POSITIVO", etiqueta: "Ajuste positivo", ayuda: "El conteo encontró más unidades.", soloAjuste: true },
  { valor: "AJUSTE_NEGATIVO", etiqueta: "Ajuste negativo", ayuda: "El conteo encontró menos unidades.", soloAjuste: true },
];

const sumaStock = (tipo: TipoMovimiento) => tipo === "ENTRADA" || tipo === "AJUSTE_POSITIVO";

/**
 * Registra una recepción, salida o ajuste (HU-03). En productos con número de serie se ingresa
 * cada serie al recibir y se eligen las unidades al sacar.
 */
export function FormularioMovimiento({ ubicaciones, puedeAjustar, inicial, onRegistrado, onCancelar }: Props) {
  const { fetchAutenticado } = useSesion();
  const [tipo, setTipo] = useState<TipoMovimiento>("ENTRADA");
  const [productoId, setProductoId] = useState(inicial ? String(inicial.productoId) : "");
  const [ubicacionId, setUbicacionId] = useState(inicial ? String(inicial.ubicacionId) : "");
  const [productos, setProductos] = useState<Producto[]>([]);
  const [unidades, setUnidades] = useState<{ clave: string; lista: Unidad[] }>({ clave: "", lista: [] });
  const [seleccionadas, setSeleccionadas] = useState<Set<string>>(new Set());
  const [errores, setErrores] = useState<Record<string, string>>({});
  const [errorGeneral, setErrorGeneral] = useState<string | null>(null);
  const [enviando, setEnviando] = useState(false);

  const producto = productos.find((p) => String(p.id) === productoId);
  const serializado = producto?.serializado ?? false;
  const claveUnidades = `${productoId}-${ubicacionId}`;
  const necesitaUnidades = serializado && !sumaStock(tipo) && productoId !== "" && ubicacionId !== "";

  // Productos activos del catálogo (la tienda tiene pocos: una sola página alcanza).
  useEffect(() => {
    let vigente = true;
    fetchAutenticado("/api/productos?tamano=100")
      .then(async (respuesta) => {
        if (vigente && respuesta.ok) setProductos(((await respuesta.json()) as Pagina<Producto>).contenido);
      })
      .catch(() => vigente && setErrorGeneral("No hay conexión con el servidor."));
    return () => {
      vigente = false;
    };
  }, [fetchAutenticado]);

  // Para sacar unidades con número de serie: las disponibles de ese producto en esa ubicación.
  useEffect(() => {
    if (!necesitaUnidades) return;
    let vigente = true;
    const parametros = new URLSearchParams({ productoId, ubicacionId });
    fetchAutenticado(`/api/inventario/unidades?${parametros}`)
      .then(async (respuesta) => {
        if (vigente && respuesta.ok) setUnidades({ clave: claveUnidades, lista: (await respuesta.json()) as Unidad[] });
      })
      .catch(() => vigente && setErrorGeneral("No hay conexión con el servidor."));
    return () => {
      vigente = false;
    };
  }, [fetchAutenticado, necesitaUnidades, productoId, ubicacionId, claveUnidades]);

  function elegirProductoOUbicacion(cambio: () => void) {
    cambio();
    setSeleccionadas(new Set());
    setErrores({});
    setErrorGeneral(null);
  }

  function alternarUnidad(serie: string) {
    setSeleccionadas((actuales) => {
      const nuevas = new Set(actuales);
      if (nuevas.has(serie)) nuevas.delete(serie);
      else nuevas.add(serie);
      return nuevas;
    });
  }

  async function enviar(evento: FormEvent<HTMLFormElement>) {
    evento.preventDefault();
    const formulario = new FormData(evento.currentTarget);
    const texto = (campo: string) => String(formulario.get(campo) ?? "").trim();
    const numerosSerie = !serializado
      ? undefined
      : sumaStock(tipo)
        ? texto("series").split(/[\s,;]+/).filter(Boolean)
        : Array.from(seleccionadas);
    const datos = {
      tipo,
      productoId: productoId ? Number(productoId) : null,
      ubicacionId: ubicacionId ? Number(ubicacionId) : null,
      cantidad: serializado ? undefined : Number(texto("cantidad")) || null,
      numerosSerie,
      motivo: texto("motivo") || null,
      referencia: texto("referencia") || null,
    };

    setEnviando(true);
    setErrores({});
    setErrorGeneral(null);
    try {
      const respuesta = await fetchAutenticado("/api/inventario/movimientos", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(datos),
      });
      if (respuesta.ok) {
        const { saldo } = (await respuesta.json()) as { saldo: Saldo };
        const hecho = { ENTRADA: "Recepción registrada", SALIDA: "Salida registrada", AJUSTE_POSITIVO: "Ajuste registrado", AJUSTE_NEGATIVO: "Ajuste registrado" }[tipo];
        onRegistrado(saldo, `${hecho}: «${saldo.producto.nombre}» quedó con ${saldo.fisica} en ${saldo.ubicacion.nombre}.`);
        return;
      }
      const problema = (await respuesta.json().catch(() => ({}))) as Problema;
      setErrores(problema.errores ?? {});
      setErrorGeneral(problema.errores ? "Revisa los campos marcados." : (problema.detail ?? "No se pudo registrar."));
    } catch {
      setErrorGeneral("No hay conexión con el servidor.");
    } finally {
      setEnviando(false);
    }
  }

  const control =
    "mt-1 block w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-base text-slate-900 focus:border-teal-600 focus:outline-none focus:ring-2 focus:ring-teal-600/30 aria-[invalid=true]:border-red-500";
  const invalido = (nombre: string) => ({
    "aria-invalid": Boolean(errores[nombre]),
    "aria-describedby": errores[nombre] ? `error-${nombre}` : undefined,
  });
  const tiposVisibles = TIPOS.filter((t) => !t.soloAjuste || puedeAjustar);
  const unidadesActuales = unidades.clave === claveUnidades ? unidades.lista : [];

  return (
    <form onSubmit={enviar} className="mt-4 rounded-xl border border-teal-200 bg-white p-5" aria-labelledby="titulo-movimiento">
      <h2 id="titulo-movimiento" className="text-lg font-semibold text-[#12304A]">Registrar movimiento</h2>

      <fieldset className="mt-4">
        <legend className="text-sm font-medium text-slate-700">Tipo</legend>
        <div className="mt-2 grid gap-2 sm:grid-cols-2 lg:grid-cols-4">
          {tiposVisibles.map((t) => (
            <label key={t.valor}
              className={`flex cursor-pointer flex-col rounded-lg border px-3 py-2 text-sm ${tipo === t.valor ? "border-teal-600 bg-teal-50" : "border-slate-300"}`}>
              <span className="flex items-center gap-2 font-medium text-slate-900">
                <input type="radio" name="tipo" value={t.valor} checked={tipo === t.valor}
                  onChange={() => elegirProductoOUbicacion(() => setTipo(t.valor))} className="h-4 w-4 accent-teal-700" />
                {t.etiqueta}
              </span>
              <span className="mt-0.5 text-xs text-slate-600">{t.ayuda}</span>
            </label>
          ))}
        </div>
      </fieldset>

      <div className="mt-4 grid gap-4 sm:grid-cols-2">
        <Campo nombre="productoId" error={errores.productoId} etiqueta="Producto">
          <select id="movimiento-productoId" value={productoId} required
            onChange={(e) => elegirProductoOUbicacion(() => setProductoId(e.target.value))} className={control} {...invalido("productoId")}>
            <option value="">Elige un producto</option>
            {productos.map((p) => <option key={p.id} value={p.id}>{p.nombre} ({p.sku})</option>)}
          </select>
        </Campo>
        <Campo nombre="ubicacionId" error={errores.ubicacionId} etiqueta="Ubicación">
          <select id="movimiento-ubicacionId" value={ubicacionId} required
            onChange={(e) => elegirProductoOUbicacion(() => setUbicacionId(e.target.value))} className={control} {...invalido("ubicacionId")}>
            <option value="">Elige una ubicación</option>
            {ubicaciones.map((u) => <option key={u.id} value={u.id}>{u.nombre}</option>)}
          </select>
        </Campo>

        {producto && !serializado && (
          <Campo nombre="cantidad" error={errores.cantidad} etiqueta="Cantidad">
            <input id="movimiento-cantidad" name="cantidad" type="number" inputMode="numeric" min={1} max={100000} step={1} required
              className={control} {...invalido("cantidad")} />
          </Campo>
        )}

        {producto && serializado && sumaStock(tipo) && (
          <div className="sm:col-span-2">
            <Campo nombre="numerosSerie" error={errores.numerosSerie} etiqueta="Números de serie (uno por línea)">
              <textarea id="movimiento-numerosSerie" name="series" rows={3} required placeholder={"MX25000001\nMX25000002"}
                className={`${control} font-mono`} {...invalido("numerosSerie")} />
            </Campo>
          </div>
        )}

        {necesitaUnidades && (
          <fieldset className="sm:col-span-2">
            <legend className="text-sm font-medium text-slate-700">Unidades que salen</legend>
            {unidadesActuales.length === 0 ? (
              <p className="mt-1 text-sm text-slate-500">No hay unidades disponibles de este producto en esta ubicación.</p>
            ) : (
              <div className="mt-2 flex flex-wrap gap-2">
                {unidadesActuales.map((u) => (
                  <label key={u.id} className={`flex cursor-pointer items-center gap-2 rounded-lg border px-3 py-1.5 font-mono text-sm ${seleccionadas.has(u.numeroSerie) ? "border-teal-600 bg-teal-50" : "border-slate-300"}`}>
                    <input type="checkbox" checked={seleccionadas.has(u.numeroSerie)} onChange={() => alternarUnidad(u.numeroSerie)}
                      className="h-4 w-4 accent-teal-700" />
                    {u.numeroSerie}
                  </label>
                ))}
              </div>
            )}
          </fieldset>
        )}

        <Campo nombre="motivo" error={errores.motivo} etiqueta={tipo === "ENTRADA" ? "Motivo (opcional)" : "Motivo"}>
          <input id="movimiento-motivo" name="motivo" maxLength={300} required={tipo !== "ENTRADA"}
            placeholder={tipo === "ENTRADA" ? "" : tipo === "SALIDA" ? "Devolución a proveedor" : "Conteo del día"}
            className={control} {...invalido("motivo")} />
        </Campo>
        <Campo nombre="referencia" error={errores.referencia} etiqueta="Referencia (opcional)">
          <input id="movimiento-referencia" name="referencia" maxLength={120} placeholder="Guía o factura N.º" className={control} {...invalido("referencia")} />
        </Campo>
      </div>

      {errorGeneral && <p role="alert" className="mt-4 text-sm text-red-700">{errorGeneral}</p>}

      <div className="mt-5 flex flex-wrap gap-3">
        <button type="submit" disabled={enviando}
          className="rounded-lg bg-[#12304A] px-4 py-2.5 font-semibold text-white hover:bg-[#1b4467] focus:outline-none focus:ring-2 focus:ring-teal-600 focus:ring-offset-2 disabled:opacity-60">
          {enviando ? "Registrando…" : "Registrar"}
        </button>
        <button type="button" onClick={onCancelar}
          className="rounded-lg border border-slate-300 bg-white px-4 py-2.5 font-medium text-slate-700 hover:bg-slate-50 focus:outline-none focus:ring-2 focus:ring-teal-600">
          Cancelar
        </button>
      </div>
    </form>
  );
}

function Campo({ nombre, etiqueta, error, children }: { nombre: string; etiqueta: string; error?: string; children: ReactNode }) {
  return (
    <div>
      <label htmlFor={`movimiento-${nombre}`} className="text-sm font-medium text-slate-700">{etiqueta}</label>
      {children}
      {error && <p id={`error-${nombre}`} className="mt-1 text-sm text-red-700">{error}</p>}
    </div>
  );
}
