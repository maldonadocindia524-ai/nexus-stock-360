"use client";

import { useRouter } from "next/navigation";
import { useEffect, useState, type FormEvent } from "react";

import { useSesion } from "@/lib/sesion";

/** Formulario de email y contraseña. Al ingresar, lleva al panel. */
export function FormularioIngreso() {
  const { sesion, iniciarSesion } = useSesion();
  const router = useRouter();
  const [error, setError] = useState<string | null>(null);
  const [enviando, setEnviando] = useState(false);

  // Si ya hay una sesión abierta, no tiene sentido mostrar el formulario.
  useEffect(() => {
    if (sesion.estado === "autenticado") router.replace("/panel");
  }, [sesion.estado, router]);

  async function enviar(evento: FormEvent<HTMLFormElement>) {
    evento.preventDefault();
    const datos = new FormData(evento.currentTarget);
    setEnviando(true);
    setError(null);
    const resultado = await iniciarSesion(String(datos.get("email")), String(datos.get("contrasena")));
    setEnviando(false);
    if (resultado.ok) {
      router.replace("/panel");
    } else {
      setError(resultado.mensaje);
    }
  }

  const campo =
    "mt-1 block w-full rounded-lg border border-slate-300 bg-white px-3 py-2.5 text-base text-slate-900 " +
    "focus:border-teal-600 focus:outline-none focus:ring-2 focus:ring-teal-600/30";

  return (
    <form onSubmit={enviar} className="mt-6 space-y-4 rounded-xl border border-slate-200 bg-white p-5" noValidate={false}>
      <div>
        <label htmlFor="email" className="block text-sm font-medium text-slate-700">
          Email
        </label>
        <input id="email" name="email" type="email" required autoComplete="username" inputMode="email" className={campo} />
      </div>
      <div>
        <label htmlFor="contrasena" className="block text-sm font-medium text-slate-700">
          Contraseña
        </label>
        <input
          id="contrasena"
          name="contrasena"
          type="password"
          required
          maxLength={128}
          autoComplete="current-password"
          className={campo}
        />
      </div>

      <p role="alert" aria-live="assertive" className="min-h-5 text-sm text-red-700">
        {error}
      </p>

      <button
        type="submit"
        disabled={enviando}
        className="w-full rounded-lg bg-[#12304A] px-4 py-2.5 font-semibold text-white hover:bg-[#1b4467] focus:outline-none focus:ring-2 focus:ring-teal-600 focus:ring-offset-2 disabled:opacity-60"
      >
        {enviando ? "Ingresando…" : "Ingresar"}
      </button>
    </form>
  );
}
