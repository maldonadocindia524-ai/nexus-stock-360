"use client";

import { useState, type FormEvent } from "react";

import type { Opcion, Problema } from "@/lib/catalogo";
import { useSesion } from "@/lib/sesion";

type Props = {
  tipo: "categoria" | "marca";
  existentes: Opcion[];
  onCreada: () => void;
};

const TEXTOS = {
  categoria: { titulo: "Categorías", ruta: "/api/categorias", etiqueta: "Nueva categoría", creada: "Categoría creada." },
  marca: { titulo: "Marcas", ruta: "/api/marcas", etiqueta: "Nueva marca", creada: "Marca creada." },
};

/** Lista de categorías o marcas con un campo para agregar una nueva (solo administración). */
export function FormularioClasificacion({ tipo, existentes, onCreada }: Props) {
  const { fetchAutenticado } = useSesion();
  const [mensaje, setMensaje] = useState<{ ok: boolean; texto: string } | null>(null);
  const textos = TEXTOS[tipo];

  async function enviar(evento: FormEvent<HTMLFormElement>) {
    evento.preventDefault();
    const formulario = evento.currentTarget;
    const nombre = String(new FormData(formulario).get("nombre"));
    const respuesta = await fetchAutenticado(textos.ruta, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ nombre }),
    });
    if (respuesta.ok) {
      formulario.reset();
      setMensaje({ ok: true, texto: textos.creada });
      onCreada();
    } else {
      const problema = (await respuesta.json().catch(() => ({}))) as Problema;
      setMensaje({ ok: false, texto: problema.errores?.nombre ?? problema.detail ?? "No se pudo crear." });
    }
  }

  return (
    <div className="rounded-xl border border-slate-200 bg-white p-4">
      <h3 className="font-semibold text-slate-800">{textos.titulo} ({existentes.length})</h3>
      <p className="mt-1 text-sm text-slate-600">{existentes.map((o) => o.nombre).join(" · ")}</p>
      <form onSubmit={enviar} className="mt-3 flex gap-2">
        <label htmlFor={`nueva-${tipo}`} className="sr-only">{textos.etiqueta}</label>
        <input
          id={`nueva-${tipo}`}
          name="nombre"
          required
          minLength={2}
          maxLength={80}
          placeholder={textos.etiqueta}
          className="min-w-0 flex-1 rounded-lg border border-slate-300 px-3 py-2 text-base focus:border-teal-600 focus:outline-none focus:ring-2 focus:ring-teal-600/30"
        />
        <button type="submit" className="rounded-lg border border-[#12304A] px-3 py-2 text-sm font-semibold text-[#12304A] hover:bg-slate-100">
          Agregar
        </button>
      </form>
      <p role="status" aria-live="polite" className={`mt-2 min-h-5 text-sm ${mensaje?.ok ? "text-emerald-700" : "text-red-700"}`}>
        {mensaje?.texto}
      </p>
    </div>
  );
}
