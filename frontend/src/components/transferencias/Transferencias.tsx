"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState } from "react";

import { fechaHora, type Pagina, type Problema, type Ubicacion } from "@/lib/inventario";
import { COLOR_ESTADO, NOMBRE_ESTADO, type EstadoTransferencia, type Transferencia } from "@/lib/transferencias";
import { useSesion } from "@/lib/sesion";

import { FormularioTransferencia } from "./FormularioTransferencia";

const FILTROS: { valor: EstadoTransferencia | ""; etiqueta: string }[] = [
  { valor: "", etiqueta: "Todas" },
  { valor: "PREPARADA", etiqueta: "Preparadas" },
  { valor: "ENVIADA", etiqueta: "En tránsito" },
  { valor: "RECIBIDA", etiqueta: "Recibidas" },
  { valor: "ANULADA", etiqueta: "Anuladas" },
];

type Accion = "enviar" | "recibir" | "anular";

const HECHO: Record<Accion, string> = {
  enviar: "se envió: el stock salió del origen y va en tránsito",
  recibir: "se recibió: el stock ya está en el destino",
  anular: "se anuló",
};

/**
 * Transferencias entre bodega y tienda (HU-04). Bodega, supervisión y administración preparan,
 * envían y anulan; cualquier persona del personal confirma la llegada.
 */
export function Transferencias() {
  const { sesion, fetchAutenticado } = useSesion();
  const router = useRouter();
  const rol = sesion.estado === "autenticado" ? sesion.usuario.rol : null;
  const esCliente = rol === "CLIENTE";
  const puedeOperar = rol === "ADMINISTRADOR" || rol === "SUPERVISOR" || rol === "BODEGUERO";

  const [estado, setEstado] = useState<EstadoTransferencia | "">("");
  const [pagina, setPagina] = useState(0);
  const [resultado, setResultado] = useState<Pagina<Transferencia> | null>(null);
  const [ubicaciones, setUbicaciones] = useState<Ubicacion[]>([]);
  const [creando, setCreando] = useState(false);
  const [aviso, setAviso] = useState<{ texto: string; error: boolean } | null>(null);
  const [ocupada, setOcupada] = useState<number | null>(null);
  const [recargas, setRecargas] = useState(0);

  useEffect(() => {
    if (sesion.estado === "anonimo") router.replace("/ingresar");
  }, [sesion.estado, router]);

  useEffect(() => {
    if (sesion.estado !== "autenticado" || esCliente) return;
    let vigente = true;
    fetchAutenticado("/api/ubicaciones")
      .then(async (respuesta) => {
        if (vigente && respuesta.ok) setUbicaciones((await respuesta.json()) as Ubicacion[]);
      })
      .catch(() => undefined);
    return () => {
      vigente = false;
    };
  }, [sesion.estado, esCliente, fetchAutenticado]);

  useEffect(() => {
    if (sesion.estado !== "autenticado" || esCliente) return;
    let vigente = true;
    const parametros = new URLSearchParams({ pagina: String(pagina), tamano: "10" });
    if (estado) parametros.set("estado", estado);
    fetchAutenticado(`/api/transferencias?${parametros}`)
      .then(async (respuesta) => {
        if (!vigente) return;
        if (respuesta.ok) setResultado((await respuesta.json()) as Pagina<Transferencia>);
        else setAviso({ texto: "No se pudieron cargar las transferencias.", error: true });
      })
      .catch(() => vigente && setAviso({ texto: "No hay conexión con el servidor.", error: true }));
    return () => {
      vigente = false;
    };
  }, [sesion.estado, esCliente, fetchAutenticado, estado, pagina, recargas]);

  async function ejecutar(transferencia: Transferencia, accion: Accion) {
    if (accion === "anular" && !window.confirm(`¿Anular la transferencia ${transferencia.codigo}?`)) return;
    setOcupada(transferencia.id);
    setAviso(null);
    try {
      const respuesta = await fetchAutenticado(`/api/transferencias/${transferencia.id}/${accion}`, { method: "POST" });
      if (respuesta.ok) {
        setAviso({ texto: `${transferencia.codigo} ${HECHO[accion]}.`, error: false });
      } else {
        const problema = (await respuesta.json().catch(() => ({}))) as Problema;
        setAviso({ texto: problema.detail ?? "No se pudo completar la acción.", error: true });
      }
    } catch {
      setAviso({ texto: "No hay conexión con el servidor.", error: true });
    } finally {
      setOcupada(null);
      setRecargas((n) => n + 1);
    }
  }

  if (sesion.estado !== "autenticado") {
    return <main className="flex flex-1 items-center justify-center p-8 text-slate-500" aria-busy="true">Cargando…</main>;
  }

  if (esCliente) {
    return (
      <main className="mx-auto w-full max-w-4xl flex-1 px-5 py-10">
        <p className="text-slate-700">Esta sección es para el personal de la tienda.</p>
        <Link href="/panel" className="mt-4 inline-block text-teal-700 underline">Volver al panel</Link>
      </main>
    );
  }

  return (
    <main className="mx-auto w-full max-w-5xl flex-1 px-5 py-8 sm:py-12">
      <Link href="/panel" className="text-sm font-medium text-teal-700 hover:underline">← Volver al panel</Link>
      <header className="mt-2 flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-[#12304A] sm:text-3xl">Transferencias</h1>
          <p className="mt-1 text-slate-600">
            {puedeOperar ? "Reposición entre bodega y tienda: preparar, enviar y confirmar la llegada." : "Confirma la llegada de la mercadería a la tienda."}
          </p>
        </div>
        {puedeOperar && !creando && (
          <button type="button" onClick={() => { setAviso(null); setCreando(true); }}
            className="rounded-lg bg-[#12304A] px-4 py-2.5 font-semibold text-white hover:bg-[#1b4467] focus:outline-none focus:ring-2 focus:ring-teal-600 focus:ring-offset-2">
            Nueva transferencia
          </button>
        )}
      </header>

      <p role="status" aria-live="polite" className={`mt-4 min-h-5 text-sm ${aviso?.error ? "text-red-700" : "text-emerald-700"}`}>{aviso?.texto}</p>

      {puedeOperar && creando && ubicaciones.length > 0 && (
        <FormularioTransferencia
          ubicaciones={ubicaciones}
          onCreada={(t) => {
            setCreando(false);
            setAviso({ texto: `${t.codigo} quedó preparada con ${t.unidades} unidades. Envíala cuando salga de ${t.origen.nombre}.`, error: false });
            setEstado("");
            setPagina(0);
            setRecargas((n) => n + 1);
          }}
          onCancelar={() => setCreando(false)}
        />
      )}

      <nav aria-label="Filtrar por estado" className="mt-6 flex flex-wrap gap-2">
        {FILTROS.map((f) => (
          <button key={f.valor} type="button" aria-pressed={estado === f.valor}
            onClick={() => { setEstado(f.valor); setPagina(0); }}
            className={`rounded-full border px-3 py-1.5 text-sm font-medium ${estado === f.valor ? "border-[#12304A] bg-[#12304A] text-white" : "border-slate-300 bg-white text-slate-700 hover:bg-slate-50"}`}>
            {f.etiqueta}
          </button>
        ))}
      </nav>

      <ul className="mt-4 space-y-3" aria-label="Transferencias">
        {resultado?.contenido.map((t) => (
          <li key={t.id} className="rounded-xl border border-slate-200 bg-white p-4 sm:p-5">
            <div className="flex flex-wrap items-start justify-between gap-3">
              <div>
                <p className="flex flex-wrap items-center gap-2">
                  <span className="font-mono text-sm font-semibold text-slate-900">{t.codigo}</span>
                  <span className={`rounded-full px-2 py-0.5 text-xs font-medium ${COLOR_ESTADO[t.estado]}`}>{NOMBRE_ESTADO[t.estado]}</span>
                </p>
                <p className="mt-1 font-medium text-slate-900">{t.origen.nombre} → {t.destino.nombre}</p>
                <p className="mt-0.5 text-xs text-slate-600">
                  Preparada por {t.creadaPor} el {fechaHora(t.creadaEn)}
                  {t.recibidaEn && <> · recibida el {fechaHora(t.recibidaEn)}</>}
                </p>
              </div>
              <div className="flex flex-wrap gap-2">
                {t.estado === "PREPARADA" && puedeOperar && (
                  <>
                    <button type="button" disabled={ocupada === t.id} onClick={() => void ejecutar(t, "enviar")}
                      className="rounded-lg bg-[#12304A] px-3 py-2 text-sm font-semibold text-white hover:bg-[#1b4467] disabled:opacity-60">
                      Enviar
                    </button>
                    <button type="button" disabled={ocupada === t.id} onClick={() => void ejecutar(t, "anular")}
                      className="rounded-lg border border-slate-300 px-3 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-60">
                      Anular
                    </button>
                  </>
                )}
                {t.estado === "ENVIADA" && (
                  <button type="button" disabled={ocupada === t.id} onClick={() => void ejecutar(t, "recibir")}
                    className="rounded-lg bg-teal-700 px-3 py-2 text-sm font-semibold text-white hover:bg-teal-800 disabled:opacity-60">
                    Confirmar recepción
                  </button>
                )}
              </div>
            </div>
            <ul className="mt-3 divide-y divide-slate-100 border-t border-slate-100 text-sm">
              {t.lineas.map((l) => (
                <li key={l.producto.id} className="flex justify-between gap-3 py-2">
                  <span className="min-w-0">
                    {l.producto.nombre}
                    {l.numerosSerie.length > 0 && <span className="ml-2 font-mono text-xs text-indigo-800">N.º {l.numerosSerie.join(", ")}</span>}
                  </span>
                  <span className="font-medium tabular-nums">{l.cantidad} u.</span>
                </li>
              ))}
            </ul>
          </li>
        ))}
        {resultado && resultado.contenido.length === 0 && (
          <li className="rounded-xl border border-dashed border-slate-300 p-6 text-center text-slate-500">No hay transferencias {estado ? "en este estado" : "todavía"}.</li>
        )}
        {!resultado && <li className="p-6 text-center text-slate-500">Cargando transferencias…</li>}
      </ul>

      {resultado && resultado.totalPaginas > 1 && (
        <nav aria-label="Páginas" className="mt-4 flex items-center justify-between text-sm text-slate-700">
          <button type="button" disabled={resultado.pagina === 0} onClick={() => setPagina(resultado.pagina - 1)}
            className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 disabled:opacity-40">Más recientes</button>
          <span>Página {resultado.pagina + 1} de {resultado.totalPaginas}</span>
          <button type="button" disabled={resultado.pagina + 1 >= resultado.totalPaginas} onClick={() => setPagina(resultado.pagina + 1)}
            className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 disabled:opacity-40">Más antiguas</button>
        </nav>
      )}

      <p className="mt-6 text-sm text-slate-600">
        El stock en tránsito se ve en <Link href="/panel/inventario" className="font-medium text-teal-700 underline">Inventario</Link>.
      </p>
    </main>
  );
}
