"use client";

import { useState, type FormEvent, type ReactNode } from "react";

import type { DatosProducto, Opcion, Problema, Producto } from "@/lib/catalogo";
import { useSesion } from "@/lib/sesion";

type Props = {
  /** null para crear un producto nuevo. */
  producto: Producto | null;
  categorias: Opcion[];
  marcas: Opcion[];
  onGuardado: (producto: Producto, creado: boolean) => void;
  onCancelar: () => void;
};

/** Formulario para crear o editar un producto. Muestra los errores de la API junto a cada campo. */
export function FormularioProducto({ producto, categorias, marcas, onGuardado, onCancelar }: Props) {
  const { fetchAutenticado } = useSesion();
  const [errores, setErrores] = useState<Record<string, string>>({});
  const [errorGeneral, setErrorGeneral] = useState<string | null>(null);
  const [enviando, setEnviando] = useState(false);
  const creando = producto === null;

  async function enviar(evento: FormEvent<HTMLFormElement>) {
    evento.preventDefault();
    const formulario = new FormData(evento.currentTarget);
    const datos: DatosProducto = {
      sku: String(formulario.get("sku")),
      nombre: String(formulario.get("nombre")),
      categoriaId: Number(formulario.get("categoriaId")),
      marcaId: Number(formulario.get("marcaId")),
      precio: Number(formulario.get("precio")),
      ...(creando ? { serializado: formulario.get("serializado") === "on" } : {}),
    };
    setEnviando(true);
    setErrores({});
    setErrorGeneral(null);
    try {
      const respuesta = await fetchAutenticado(creando ? "/api/productos" : `/api/productos/${producto.id}`, {
        method: creando ? "POST" : "PUT",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(datos),
      });
      if (respuesta.ok) {
        onGuardado((await respuesta.json()) as Producto, creando);
        return;
      }
      const problema = (await respuesta.json().catch(() => ({}))) as Problema;
      setErrores(problema.errores ?? {});
      setErrorGeneral(problema.errores ? "Revisa los campos marcados." : (problema.detail ?? "No se pudo guardar."));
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

  return (
    <form onSubmit={enviar} className="mt-4 rounded-xl border border-teal-200 bg-white p-5" aria-labelledby="titulo-formulario">
      <h2 id="titulo-formulario" className="text-lg font-semibold text-[#12304A]">
        {creando ? "Nuevo producto" : `Editar «${producto.nombre}»`}
      </h2>

      <div className="mt-4 grid gap-4 sm:grid-cols-2">
        <Campo nombre="sku" error={errores.sku} etiqueta="SKU">
          <input id="producto-sku" name="sku" required defaultValue={producto?.sku} placeholder="GUI-FEN-TELE" className={`${control} font-mono uppercase`} {...invalido("sku")} />
        </Campo>
        <Campo nombre="nombre" error={errores.nombre} etiqueta="Nombre">
          <input id="producto-nombre" name="nombre" required minLength={3} maxLength={200} defaultValue={producto?.nombre} className={control} {...invalido("nombre")} />
        </Campo>
        <Campo nombre="categoriaId" error={errores.categoriaId} etiqueta="Categoría">
          <select id="producto-categoriaId" name="categoriaId" required defaultValue={producto?.categoria.id ?? ""} className={control} {...invalido("categoriaId")}>
            <option value="" disabled>Elige una categoría</option>
            {categorias.map((c) => <option key={c.id} value={c.id}>{c.nombre}</option>)}
          </select>
        </Campo>
        <Campo nombre="marcaId" error={errores.marcaId} etiqueta="Marca">
          <select id="producto-marcaId" name="marcaId" required defaultValue={producto?.marca.id ?? ""} className={control} {...invalido("marcaId")}>
            <option value="" disabled>Elige una marca</option>
            {marcas.map((m) => <option key={m.id} value={m.id}>{m.nombre}</option>)}
          </select>
        </Campo>
        <Campo nombre="precio" error={errores.precio} etiqueta="Precio (CLP)">
          <input id="producto-precio" name="precio" type="number" required min={0} step={1} inputMode="numeric" defaultValue={producto?.precio} className={control} {...invalido("precio")} />
        </Campo>
        <div className="flex items-center gap-2 self-end pb-2">
          {creando ? (
            <>
              <input id="producto-serializado" name="serializado" type="checkbox" className="h-5 w-5 accent-teal-700" />
              <label htmlFor="producto-serializado" className="text-sm text-slate-700">Se controla por número de serie</label>
            </>
          ) : (
            <p className="text-sm text-slate-600">
              {producto.serializado ? "Se controla por número de serie" : "Sin número de serie"} (no se puede cambiar)
            </p>
          )}
        </div>
      </div>

      <p role="alert" aria-live="assertive" className="mt-3 min-h-5 text-sm text-red-700">{errorGeneral}</p>

      <div className="mt-2 flex flex-wrap gap-3">
        <button
          type="submit"
          disabled={enviando}
          className="rounded-lg bg-[#12304A] px-4 py-2.5 font-semibold text-white hover:bg-[#1b4467] focus:outline-none focus:ring-2 focus:ring-teal-600 focus:ring-offset-2 disabled:opacity-60"
        >
          {enviando ? "Guardando…" : creando ? "Crear producto" : "Guardar cambios"}
        </button>
        <button type="button" onClick={onCancelar} className="rounded-lg border border-slate-300 bg-white px-4 py-2.5 font-medium text-slate-700 hover:bg-slate-100">
          Cancelar
        </button>
      </div>
    </form>
  );
}

/** Etiqueta, control y mensaje de error de un campo. Fuera del formulario para que React no lo vuelva a crear. */
function Campo({ nombre, etiqueta, error, children }: { nombre: string; etiqueta: string; error?: string; children: ReactNode }) {
  return (
    <div>
      <label htmlFor={`producto-${nombre}`} className="block text-sm font-medium text-slate-700">{etiqueta}</label>
      {children}
      {error && <p id={`error-${nombre}`} className="mt-1 text-sm text-red-700">{error}</p>}
    </div>
  );
}
