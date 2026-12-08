"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState } from "react";

import { pesos } from "@/lib/catalogo";
import { fechaHora, type Pagina, type Problema } from "@/lib/inventario";
import {
  COLOR_ESTADO_PAGO,
  COLOR_ESTADO_PEDIDO,
  NOMBRE_ESTADO_PAGO,
  NOMBRE_ESTADO_PEDIDO,
  OPCIONES_SIMULADOR,
  hora,
  pagoEnCurso,
  restante,
  type Pago,
  type Pedido,
  type RespuestaSimulada,
} from "@/lib/pedidos";
import { useSesion } from "@/lib/sesion";

/**
 * Pedidos del cliente (HU-05) y su pago simulado (HU-10). Un pedido pendiente de pago tiene su stock
 * reservado hasta la hora de vencimiento: se muestra la cuenta regresiva, se puede pagar con el
 * simulador académico o cancelar. Al aprobarse el pago, el pedido queda pagado y el stock sale del
 * inventario. El carrito llega con HU-07.
 */
export function MisPedidos() {
  const { sesion, fetchAutenticado } = useSesion();
  const router = useRouter();
  const esCliente = sesion.estado === "autenticado" && sesion.usuario.rol === "CLIENTE";

  const [resultado, setResultado] = useState<Pagina<Pedido> | null>(null);
  const [pagina, setPagina] = useState(0);
  const [recargas, setRecargas] = useState(0);
  const [aviso, setAviso] = useState<{ texto: string; error: boolean } | null>(null);
  const [ocupado, setOcupado] = useState<number | null>(null);
  // Hora actual para la cuenta regresiva; se toma al recibir los datos y luego cada segundo.
  const [ahora, setAhora] = useState<number | null>(null);
  // Respuesta elegida en el simulador, por pedido.
  const [respuestas, setRespuestas] = useState<Record<number, RespuestaSimulada>>({});
  // Clave de idempotencia del intento en curso, por pedido. Se conserva si se corta la conexión, para
  // que el reintento no cobre dos veces; se descarta cuando el servidor responde.
  const [claves, setClaves] = useState<Record<number, string>>({});

  useEffect(() => {
    if (sesion.estado === "anonimo") router.replace("/ingresar");
  }, [sesion.estado, router]);

  useEffect(() => {
    if (!esCliente) return;
    let vigente = true;
    fetchAutenticado(`/api/pedidos/mios?${new URLSearchParams({ pagina: String(pagina), tamano: "10" })}`)
      .then(async (respuesta) => {
        if (!vigente) return;
        if (respuesta.ok) {
          setResultado((await respuesta.json()) as Pagina<Pedido>);
          setAhora(Date.now());
        }
        else setAviso({ texto: "No se pudieron cargar tus pedidos.", error: true });
      })
      .catch(() => vigente && setAviso({ texto: "No hay conexión con el servidor.", error: true }));
    return () => {
      vigente = false;
    };
  }, [esCliente, fetchAutenticado, pagina, recargas]);

  // Reloj para la cuenta regresiva de las reservas.
  const hayPendientes = resultado?.contenido.some((p) => p.estado === "PENDIENTE_PAGO") ?? false;
  useEffect(() => {
    if (!hayPendientes) return;
    const reloj = window.setInterval(() => setAhora(Date.now()), 1000);
    // El servidor libera las reservas vencidas cada 30 s: se vuelve a consultar para ver el estado real.
    const consulta = window.setInterval(() => setRecargas((n) => n + 1), 30000);
    return () => {
      window.clearInterval(reloj);
      window.clearInterval(consulta);
    };
  }, [hayPendientes]);

  async function cancelar(pedido: Pedido) {
    if (!window.confirm(`¿Cancelar el pedido ${pedido.codigo}? Los productos quedarán disponibles para otros clientes.`)) return;
    setOcupado(pedido.id);
    setAviso(null);
    try {
      const respuesta = await fetchAutenticado(`/api/pedidos/${pedido.id}/cancelar`, { method: "POST" });
      if (respuesta.ok) {
        setAviso({ texto: `${pedido.codigo} se canceló y su reserva se liberó.`, error: false });
      } else {
        const problema = (await respuesta.json().catch(() => ({}))) as Problema;
        setAviso({ texto: problema.detail ?? "No se pudo cancelar el pedido.", error: true });
      }
    } catch {
      setAviso({ texto: "No hay conexión con el servidor.", error: true });
    } finally {
      setOcupado(null);
      setRecargas((n) => n + 1);
    }
  }

  async function pagar(pedido: Pedido) {
    const respuestaSimulada = respuestas[pedido.id] ?? "APROBAR";
    const clave = claves[pedido.id] ?? crypto.randomUUID();
    setClaves((actuales) => ({ ...actuales, [pedido.id]: clave }));
    setOcupado(pedido.id);
    setAviso(null);
    try {
      const respuesta = await fetchAutenticado("/api/pagos", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ pedidoId: pedido.id, idempotencyKey: clave, respuesta: respuestaSimulada }),
      });
      setClaves((actuales) => sinClave(actuales, pedido.id));
      if (respuesta.ok) {
        const pago = (await respuesta.json()) as Pago;
        setAviso({ texto: mensajePago(pago, pedido), error: pago.estado === "RECHAZADO" });
      } else {
        const problema = (await respuesta.json().catch(() => ({}))) as Problema;
        setAviso({ texto: problema.detail ?? "No se pudo registrar el pago.", error: true });
      }
    } catch {
      setAviso({
        texto: "Se cortó la conexión con el servidor. Vuelve a presionar «Pagar»: se reintentará el mismo pago, sin cobrar dos veces.",
        error: true,
      });
    } finally {
      setOcupado(null);
      setRecargas((n) => n + 1);
    }
  }

  async function accionPago(pedido: Pedido, pago: Pago, accion: "aprobar" | "rechazar" | "cancelar") {
    setOcupado(pedido.id);
    setAviso(null);
    try {
      const respuesta = accion === "cancelar"
        ? await fetchAutenticado(`/api/pagos/${pago.id}/cancelar`, { method: "POST" })
        : await fetchAutenticado(`/api/pagos/${pago.id}/resolver`, {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ resultado: accion === "aprobar" ? "APROBADO" : "RECHAZADO" }),
        });
      if (respuesta.ok) {
        const actualizado = (await respuesta.json()) as Pago;
        setAviso({ texto: mensajePago(actualizado, pedido), error: actualizado.estado === "RECHAZADO" });
      } else {
        const problema = (await respuesta.json().catch(() => ({}))) as Problema;
        setAviso({ texto: problema.detail ?? "No se pudo actualizar el pago.", error: true });
      }
    } catch {
      setAviso({ texto: "No hay conexión con el servidor.", error: true });
    } finally {
      setOcupado(null);
      setRecargas((n) => n + 1);
    }
  }

  if (sesion.estado !== "autenticado") {
    return <main className="flex flex-1 items-center justify-center p-8 text-slate-500" aria-busy="true">Cargando…</main>;
  }

  if (!esCliente) {
    return (
      <main className="mx-auto w-full max-w-4xl flex-1 px-5 py-10">
        <p className="text-slate-700">Esta sección es para clientes de la tienda web.</p>
        <Link href="/panel" className="mt-4 inline-block text-teal-700 underline">Volver al panel</Link>
      </main>
    );
  }

  return (
    <main className="mx-auto w-full max-w-4xl flex-1 px-5 py-8 sm:py-12">
      <Link href="/panel" className="text-sm font-medium text-teal-700 hover:underline">← Volver al panel</Link>
      <h1 className="mt-2 text-2xl font-bold text-[#12304A] sm:text-3xl">Mis pedidos</h1>
      <p className="mt-1 text-slate-600">
        Mientras un pedido está pendiente de pago, sus productos quedan reservados para ti y nadie más puede comprarlos.
      </p>

      <p role="status" aria-live="polite" className={`mt-4 min-h-5 text-sm ${aviso?.error ? "text-red-700" : "text-emerald-700"}`}>{aviso?.texto}</p>

      <ul className="mt-2 space-y-4" aria-label="Pedidos">
        {resultado?.contenido.map((p) => {
          const quedan = p.venceEn && ahora !== null ? new Date(p.venceEn).getTime() - ahora : 0;
          const pendiente = p.estado === "PENDIENTE_PAGO";
          const enCurso = p.pagos.find(pagoEnCurso);
          return (
            <li key={p.id} className="rounded-xl border border-slate-200 bg-white p-4 sm:p-5">
              <div className="flex flex-wrap items-start justify-between gap-3">
                <div>
                  <p className="flex flex-wrap items-center gap-2">
                    <span className="font-mono text-sm font-semibold text-slate-900">{p.codigo}</span>
                    <span className={`rounded-full px-2 py-0.5 text-xs font-medium ${COLOR_ESTADO_PEDIDO[p.estado]}`}>{NOMBRE_ESTADO_PEDIDO[p.estado]}</span>
                  </p>
                  <p className="mt-1 text-xs text-slate-600">Creado el {fechaHora(p.creadoEn)}</p>
                </div>
                <p className="ml-auto text-right">
                  <span className="block text-xl font-bold tabular-nums text-slate-900">{pesos(p.total)}</span>
                  <span className="text-xs text-slate-500">total</span>
                </p>
              </div>

              {pendiente && (
                <div className={`mt-3 rounded-lg px-3 py-3 ${quedan > 0 || enCurso ? "bg-amber-50" : "bg-slate-100"}`}>
                  <p className="text-sm text-slate-800">
                    {enCurso ? (
                      <>Tu pago {enCurso.codigo} está {NOMBRE_ESTADO_PAGO[enCurso.estado].toLowerCase()}: la reserva se mantiene hasta que la pasarela responda.</>
                    ) : quedan > 0 ? (
                      <>Reservado para ti hasta las {hora(p.venceEn!)}: quedan <strong className="tabular-nums">{restante(quedan)}</strong> para pagar.</>
                    ) : (
                      <>La reserva venció: en unos segundos los productos vuelven a estar disponibles.</>
                    )}
                  </p>

                  {enCurso ? (
                    <div className="mt-3 flex flex-wrap items-center gap-2">
                      <span className="text-xs font-medium text-slate-600">Simular la respuesta de la pasarela:</span>
                      <button type="button" disabled={ocupado === p.id} onClick={() => void accionPago(p, enCurso, "aprobar")}
                        className="rounded-lg bg-teal-700 px-3 py-2 text-sm font-semibold text-white hover:bg-teal-800 disabled:opacity-60">
                        Llegó aprobado
                      </button>
                      <button type="button" disabled={ocupado === p.id} onClick={() => void accionPago(p, enCurso, "rechazar")}
                        className="rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-60">
                        Llegó rechazado
                      </button>
                      <button type="button" disabled={ocupado === p.id} onClick={() => void accionPago(p, enCurso, "cancelar")}
                        className="rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-60">
                        Cancelar este pago
                      </button>
                    </div>
                  ) : quedan > 0 && (
                    <div className="mt-3 flex flex-wrap items-end gap-2">
                      <label className="flex min-w-0 flex-col text-xs font-medium text-slate-600">
                        Respuesta simulada de la pasarela
                        <select value={respuestas[p.id] ?? "APROBAR"} disabled={ocupado === p.id}
                          onChange={(e) => setRespuestas((actuales) => ({ ...actuales, [p.id]: e.target.value as RespuestaSimulada }))}
                          className="mt-1 rounded-lg border border-slate-300 bg-white px-2 py-2 text-sm text-slate-900">
                          {OPCIONES_SIMULADOR.map((o) => <option key={o.valor} value={o.valor}>{o.texto}</option>)}
                        </select>
                      </label>
                      <button type="button" disabled={ocupado === p.id} onClick={() => void pagar(p)}
                        className="rounded-lg bg-teal-700 px-4 py-2 text-sm font-semibold text-white hover:bg-teal-800 disabled:opacity-60">
                        {claves[p.id] ? "Reintentar pago" : `Pagar ${pesos(p.total)}`}
                      </button>
                      <button type="button" disabled={ocupado === p.id} onClick={() => void cancelar(p)}
                        className="ml-auto rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-60">
                        Cancelar pedido
                      </button>
                    </div>
                  )}
                  <p className="mt-2 text-xs text-slate-500">Simulador académico: no se cobra dinero real ni se conecta a una pasarela.</p>
                </div>
              )}

              <ul className="mt-3 divide-y divide-slate-100 border-t border-slate-100 text-sm">
                {p.lineas.map((l) => (
                  <li key={l.producto.id} className="flex justify-between gap-3 py-2">
                    <span className="min-w-0">
                      {l.producto.nombre}
                      <span className="ml-1 text-slate-500">× {l.cantidad}</span>
                      {l.reservas.some((r) => r.numeroSerie) && (
                        <span className="ml-2 font-mono text-xs text-indigo-800">
                          N.º {l.reservas.map((r) => r.numeroSerie).filter(Boolean).join(", ")}
                        </span>
                      )}
                    </span>
                    <span className="font-medium tabular-nums">{pesos(l.subtotal)}</span>
                  </li>
                ))}
              </ul>

              {p.pagos.length > 0 && (
                <div className="mt-2 border-t border-slate-100 pt-2">
                  <p className="text-xs font-semibold uppercase tracking-wide text-slate-500">Pagos</p>
                  <ul className="mt-1 space-y-1 text-sm" aria-label={`Pagos de ${p.codigo}`}>
                    {p.pagos.map((pago) => (
                      <li key={pago.id} className="flex flex-wrap items-center gap-2">
                        <span className="font-mono text-xs text-slate-800">{pago.codigo}</span>
                        <span className={`rounded-full px-2 py-0.5 text-xs font-medium ${COLOR_ESTADO_PAGO[pago.estado]}`}>{NOMBRE_ESTADO_PAGO[pago.estado]}</span>
                        <span className="text-xs text-slate-500">{fechaHora(pago.creadoEn)}</span>
                        <span className="ml-auto tabular-nums text-slate-700">{pesos(pago.monto)}</span>
                      </li>
                    ))}
                  </ul>
                </div>
              )}
            </li>
          );
        })}
        {resultado && resultado.contenido.length === 0 && (
          <li className="rounded-xl border border-dashed border-slate-300 p-6 text-center text-slate-500">
            Todavía no tienes pedidos. La tienda web con carrito llega en el Sprint 5.
          </li>
        )}
        {!resultado && <li className="p-6 text-center text-slate-500">Cargando pedidos…</li>}
      </ul>

      {resultado && resultado.totalPaginas > 1 && (
        <nav aria-label="Páginas" className="mt-4 flex items-center justify-between text-sm text-slate-700">
          <button type="button" disabled={resultado.pagina === 0} onClick={() => setPagina(resultado.pagina - 1)}
            className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 disabled:opacity-40">Más recientes</button>
          <span>Página {resultado.pagina + 1} de {resultado.totalPaginas}</span>
          <button type="button" disabled={resultado.pagina + 1 >= resultado.totalPaginas} onClick={() => setPagina(resultado.pagina + 1)}
            className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 disabled:opacity-40">Más antiguos</button>
        </nav>
      )}
    </main>
  );
}

/** Qué significa para el cliente el estado en que quedó un pago. */
function mensajePago(pago: Pago, pedido: Pedido): string {
  switch (pago.estado) {
    case "APROBADO":
      return `Pago ${pago.codigo} aprobado: el pedido ${pedido.codigo} quedó pagado.`;
    case "RECHAZADO":
      return `El pago ${pago.codigo} fue rechazado. Tu reserva sigue vigente: puedes intentarlo de nuevo.`;
    case "PENDIENTE":
      return `El pago ${pago.codigo} quedó pendiente: la pasarela confirmará después.`;
    case "POR_VERIFICAR":
      return `La pasarela no respondió: el pago ${pago.codigo} queda por verificar y no se cobrará dos veces.`;
    case "CANCELADO":
      return `El pago ${pago.codigo} se canceló. Puedes pagar de nuevo mientras la reserva esté vigente.`;
  }
}

function sinClave(claves: Record<number, string>, pedidoId: number): Record<number, string> {
  const resto = { ...claves };
  delete resto[pedidoId];
  return resto;
}
