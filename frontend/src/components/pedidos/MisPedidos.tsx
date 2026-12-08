"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState } from "react";

import { pesos } from "@/lib/catalogo";
import { fechaHora, type Pagina, type Problema } from "@/lib/inventario";
import { COLOR_ESTADO_PEDIDO, NOMBRE_ESTADO_PEDIDO, hora, restante, type Pedido } from "@/lib/pedidos";
import { useSesion } from "@/lib/sesion";

/**
 * Pedidos del cliente (HU-05). Un pedido pendiente de pago tiene su stock reservado hasta la hora de
 * vencimiento: se muestra la cuenta regresiva y se puede cancelar. El pago llega con HU-10 y el
 * carrito con HU-07.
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
                <div className={`mt-3 flex flex-wrap items-center justify-between gap-3 rounded-lg px-3 py-2 ${quedan > 0 ? "bg-amber-50" : "bg-slate-100"}`}>
                  <p className="text-sm text-slate-800">
                    {quedan > 0 ? (
                      <>Reservado para ti hasta las {hora(p.venceEn!)}: quedan <strong className="tabular-nums">{restante(quedan)}</strong> para pagar.</>
                    ) : (
                      <>La reserva venció: en unos segundos los productos vuelven a estar disponibles.</>
                    )}
                  </p>
                  <button type="button" disabled={ocupado === p.id} onClick={() => void cancelar(p)}
                    className="rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-60">
                    Cancelar pedido
                  </button>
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
