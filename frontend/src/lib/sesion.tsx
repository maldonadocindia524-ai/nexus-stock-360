"use client";

/**
 * Sesión del usuario en el navegador (HU-01, informe 14.1).
 *
 * - El token de acceso (15 min) vive solo en memoria: no se guarda en localStorage.
 * - La renovación usa una cookie HttpOnly que JavaScript no puede leer; el navegador la envía sola.
 * - Al recargar la página, la sesión se recupera llamando a /api/auth/renovar.
 */

import { createContext, useCallback, useContext, useEffect, useRef, useState, type ReactNode } from "react";

export type Rol = "ADMINISTRADOR" | "SUPERVISOR" | "VENDEDOR" | "BODEGUERO" | "CLIENTE";

export type Usuario = {
  id: number;
  nombre: string;
  email: string;
  rol: Rol;
};

type RespuestaSesion = {
  tokenAcceso: string;
  tipo: "Bearer";
  expiraEnSegundos: number;
  usuario: Usuario;
};

export type ResultadoIngreso = { ok: true } | { ok: false; mensaje: string };

type EstadoSesion =
  | { estado: "cargando" }
  | { estado: "anonimo" }
  | { estado: "autenticado"; usuario: Usuario; token: string };

type ContextoSesion = {
  sesion: EstadoSesion;
  iniciarSesion: (email: string, contrasena: string) => Promise<ResultadoIngreso>;
  cerrarSesion: () => Promise<void>;
  /** fetch con el token de acceso; si vence, renueva una vez y reintenta. */
  fetchAutenticado: (ruta: string, opciones?: RequestInit) => Promise<Response>;
};

const Contexto = createContext<ContextoSesion | null>(null);

/** Se renueva un minuto antes de que venza el token de acceso. */
const MARGEN_RENOVACION_MS = 60_000;

export function SesionProvider({ children }: { children: ReactNode }) {
  const [sesion, setSesion] = useState<EstadoSesion>({ estado: "cargando" });
  const token = useRef<string | null>(null);
  /** Momento (ms) en que conviene renovar el token de acceso; null si no hay sesión. */
  const [proximaRenovacion, setProximaRenovacion] = useState<number | null>(null);

  const aplicarSesion = useCallback((datos: RespuestaSesion) => {
    token.current = datos.tokenAcceso;
    setSesion({ estado: "autenticado", usuario: datos.usuario, token: datos.tokenAcceso });
    setProximaRenovacion(Date.now() + Math.max(datos.expiraEnSegundos * 1000 - MARGEN_RENOVACION_MS, 5_000));
  }, []);

  const limpiar = useCallback(() => {
    token.current = null;
    setProximaRenovacion(null);
    setSesion({ estado: "anonimo" });
  }, []);

  // Una sola renovación a la vez: si dos llamadas usaran la misma cookie, el backend lo
  // tomaría como reutilización de un token robado y cerraría la sesión.
  const renovacionEnCurso = useRef<Promise<boolean> | null>(null);

  const renovar = useCallback((): Promise<boolean> => {
    if (renovacionEnCurso.current) return renovacionEnCurso.current;
    const peticion = (async () => {
      try {
        const respuesta = await fetch("/api/auth/renovar", { method: "POST", credentials: "same-origin" });
        if (!respuesta.ok) {
          limpiar();
          return false;
        }
        aplicarSesion((await respuesta.json()) as RespuestaSesion);
        return true;
      } catch {
        limpiar();
        return false;
      } finally {
        renovacionEnCurso.current = null;
      }
    })();
    renovacionEnCurso.current = peticion;
    return peticion;
  }, [aplicarSesion, limpiar]);

  // Al abrir o recargar la página, intenta recuperar la sesión con la cookie.
  useEffect(() => {
    void renovar();
  }, [renovar]);

  // Renueva el token de acceso un minuto antes de que venza.
  useEffect(() => {
    if (proximaRenovacion === null) return;
    const temporizador = setTimeout(() => void renovar(), Math.max(proximaRenovacion - Date.now(), 0));
    return () => clearTimeout(temporizador);
  }, [proximaRenovacion, renovar]);

  const iniciarSesion = useCallback(
    async (email: string, contrasena: string): Promise<ResultadoIngreso> => {
      try {
        const respuesta = await fetch("/api/auth/login", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          credentials: "same-origin",
          body: JSON.stringify({ email: email.trim(), contrasena }),
        });
        if (respuesta.ok) {
          aplicarSesion((await respuesta.json()) as RespuestaSesion);
          return { ok: true };
        }
        const problema = (await respuesta.json().catch(() => null)) as { detail?: string } | null;
        return { ok: false, mensaje: problema?.detail ?? "No se pudo iniciar sesión." };
      } catch {
        return { ok: false, mensaje: "No hay conexión con el servidor. Intenta de nuevo." };
      }
    },
    [aplicarSesion],
  );

  const cerrarSesion = useCallback(async () => {
    try {
      await fetch("/api/auth/cerrar-sesion", { method: "POST", credentials: "same-origin" });
    } finally {
      limpiar();
    }
  }, [limpiar]);

  const fetchAutenticado = useCallback(
    async (ruta: string, opciones: RequestInit = {}) => {
      const conToken = () =>
        fetch(ruta, {
          ...opciones,
          headers: { ...opciones.headers, Authorization: `Bearer ${token.current ?? ""}` },
        });
      const respuesta = await conToken();
      if (respuesta.status === 401 && (await renovar())) {
        return conToken();
      }
      return respuesta;
    },
    [renovar],
  );

  return (
    <Contexto.Provider value={{ sesion, iniciarSesion, cerrarSesion, fetchAutenticado }}>{children}</Contexto.Provider>
  );
}

export function useSesion(): ContextoSesion {
  const contexto = useContext(Contexto);
  if (!contexto) throw new Error("useSesion debe usarse dentro de <SesionProvider>.");
  return contexto;
}

/** Nombre para mostrar de cada rol. */
export const NOMBRE_ROL: Record<Rol, string> = {
  ADMINISTRADOR: "Administración",
  SUPERVISOR: "Supervisión",
  VENDEDOR: "Venta",
  BODEGUERO: "Bodega",
  CLIENTE: "Cliente",
};
