"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState, type FormEvent } from "react";

import { pesos, type Producto } from "@/lib/catalogo";
import { fechaHora, type Pagina, type Problema, type ProductoResumen, type Saldo, type Unidad } from "@/lib/inventario";
import {
  COLOR_ESTADO_PAGO,
  NOMBRE_ESTADO_PAGO,
  OPCIONES_SIMULADOR,
  pagoEnCurso,
  type Pago,
  type RespuestaSimulada,
} from "@/lib/pedidos";
import { useSesion } from "@/lib/sesion";
import { COLOR_ESTADO_VENTA, NOMBRE_ESTADO_VENTA, type Dispositivo, type Venta } from "@/lib/ventas";

/** Un producto en la venta que se está armando. */
type Linea = {
  producto: ProductoResumen;
  precio: number;
  disponible: number;
  cantidad: number;
  /** Unidades disponibles en la tienda y las elegidas (productos con número de serie). */
  unidades: Unidad[];
  series: string[];
};

const VENDEN = new Set(["ADMINISTRADOR", "SUPERVISOR", "VENDEDOR"]);

/**
 * Punto de venta para el mesón (HU-09). Se busca por nombre o SKU (también con lector de código de
 * barras, que termina con Enter), se arma la venta y se registra: el stock de la tienda queda apartado
 * mientras se cobra con el simulador de pagos (HU-10). Al aprobarse el pago se muestra el comprobante
 * interno, listo para imprimir.
 */
export function PuntoDeVenta() {
  const { sesion, fetchAutenticado } = useSesion();
  const router = useRouter();
  const puedeVender = sesion.estado === "autenticado" && VENDEN.has(sesion.usuario.rol);

  const [dispositivos, setDispositivos] = useState<Dispositivo[] | null>(null);
  const [posId, setPosId] = useState<number | null>(null);
  const [texto, setTexto] = useState("");
  const [resultados, setResultados] = useState<Saldo[] | null>(null);
  const [carrito, setCarrito] = useState<Linea[]>([]);
  const [venta, setVenta] = useState<Venta | null>(null);
  const [respuesta, setRespuesta] = useState<RespuestaSimulada>("APROBAR");
  // Clave de idempotencia del cobro en curso: se conserva si se corta la conexión para reintentar sin cobrar dos veces.
  const [clave, setClave] = useState<string | null>(null);
  const [recientes, setRecientes] = useState<Venta[]>([]);
  const [recargas, setRecargas] = useState(0);
  const [aviso, setAviso] = useState<{ texto: string; error: boolean } | null>(null);
  const [ocupado, setOcupado] = useState(false);

  const pos = dispositivos?.find((d) => d.id === posId) ?? null;

  useEffect(() => {
    if (sesion.estado === "anonimo") router.replace("/ingresar");
  }, [sesion.estado, router]);

  useEffect(() => {
    if (!puedeVender) return;
    let vigente = true;
    fetchAutenticado("/api/pos/dispositivos")
      .then(async (r) => {
        if (!vigente || !r.ok) return;
        const lista = (await r.json()) as Dispositivo[];
        setDispositivos(lista);
        setPosId((actual) => actual ?? lista[0]?.id ?? null);
      })
      .catch(() => vigente && setAviso({ texto: "No hay conexión con el servidor.", error: true }));
    return () => {
      vigente = false;
    };
  }, [puedeVender, fetchAutenticado]);

  // Últimas ventas de este POS, para retomar una venta pendiente o volver a ver un comprobante.
  useEffect(() => {
    if (!puedeVender || posId === null) return;
    let vigente = true;
    fetchAutenticado(`/api/ventas?${new URLSearchParams({ dispositivoId: String(posId), tamano: "5" })}`)
      .then(async (r) => {
        if (vigente && r.ok) setRecientes(((await r.json()) as Pagina<Venta>).contenido);
      })
      .catch(() => {});
    return () => {
      vigente = false;
    };
  }, [puedeVender, posId, fetchAutenticado, recargas]);

  async function problema(r: Response, porDefecto: string): Promise<string> {
    const p = (await r.json().catch(() => ({}))) as Problema;
    return p.errores ? Object.values(p.errores).join(" ") : p.detail ?? porDefecto;
  }

  async function ejecutar(accion: () => Promise<void>) {
    setOcupado(true);
    setAviso(null);
    try {
      await accion();
    } catch {
      setAviso({ texto: "No hay conexión con el servidor.", error: true });
    } finally {
      setOcupado(false);
    }
  }

  function buscar(e: FormEvent) {
    e.preventDefault();
    if (!pos || !texto.trim()) return;
    void ejecutar(async () => {
      const parametros = new URLSearchParams({ texto: texto.trim(), ubicacionId: String(pos.ubicacion.id), tamano: "8" });
      const r = await fetchAutenticado(`/api/inventario?${parametros}`);
      if (!r.ok) return setAviso({ texto: "No se pudo buscar en el inventario.", error: true });
      const encontrados = ((await r.json()) as Pagina<Saldo>).contenido;
      // Lector de código de barras: si el SKU coincide exacto y hay stock, se agrega de inmediato.
      const exacto = encontrados.find((s) => s.producto.sku.toLowerCase() === texto.trim().toLowerCase());
      if (exacto && exacto.disponible > 0 && !exacto.producto.serializado) {
        await agregar(exacto);
        setTexto("");
        setResultados(null);
      } else {
        setResultados(encontrados);
      }
    });
  }

  async function agregar(saldo: Saldo) {
    const existente = carrito.find((l) => l.producto.id === saldo.producto.id);
    if (existente) {
      if (!existente.producto.serializado) cambiarCantidad(existente.producto.id, existente.cantidad + 1);
      return;
    }
    const r = await fetchAutenticado(`/api/productos/${saldo.producto.id}`);
    if (!r.ok) return setAviso({ texto: "No se pudo obtener el precio del producto.", error: true });
    const producto = (await r.json()) as Producto;
    let unidades: Unidad[] = [];
    if (saldo.producto.serializado) {
      const u = await fetchAutenticado(`/api/inventario/unidades?${new URLSearchParams({
        productoId: String(saldo.producto.id), ubicacionId: String(saldo.ubicacion.id) })}`);
      unidades = u.ok ? ((await u.json()) as Unidad[]) : [];
    }
    setCarrito((actual) => [...actual, {
      producto: saldo.producto,
      precio: producto.precio,
      disponible: saldo.disponible,
      cantidad: 1,
      unidades,
      series: unidades.slice(0, 1).map((x) => x.numeroSerie),
    }]);
  }

  function cambiarCantidad(productoId: number, cantidad: number) {
    setCarrito((actual) => actual.map((l) => l.producto.id === productoId
      ? { ...l, cantidad: Math.min(Math.max(cantidad, 1), l.disponible) } : l));
  }

  function alternarSerie(productoId: number, serie: string) {
    setCarrito((actual) => actual.map((l) => {
      if (l.producto.id !== productoId) return l;
      const series = l.series.includes(serie) ? l.series.filter((s) => s !== serie) : [...l.series, serie];
      return { ...l, series, cantidad: series.length };
    }));
  }

  function quitar(productoId: number) {
    setCarrito((actual) => actual.filter((l) => l.producto.id !== productoId));
  }

  const totalEstimado = carrito.reduce((suma, l) => suma + l.precio * (l.producto.serializado ? l.series.length : l.cantidad), 0);
  const carritoValido = carrito.length > 0 && carrito.every((l) => !l.producto.serializado || l.series.length > 0);

  function registrar() {
    if (!pos) return;
    void ejecutar(async () => {
      const r = await fetchAutenticado("/api/ventas", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          dispositivoId: pos.id,
          lineas: carrito.map((l) => l.producto.serializado
            ? { productoId: l.producto.id, numerosSerie: l.series }
            : { productoId: l.producto.id, cantidad: l.cantidad }),
        }),
      });
      if (!r.ok) return setAviso({ texto: await problema(r, "No se pudo registrar la venta."), error: true });
      const creada = (await r.json()) as Venta;
      setVenta(creada);
      setCarrito([]);
      setResultados(null);
      setTexto("");
      setClave(null);
      setAviso({ texto: `${creada.codigo} registrada: el stock queda apartado mientras se cobra.`, error: false });
      setRecargas((n) => n + 1);
    });
  }

  async function recargarVenta(id: number) {
    const r = await fetchAutenticado(`/api/ventas/${id}`);
    if (r.ok) setVenta((await r.json()) as Venta);
    setRecargas((n) => n + 1);
  }

  function cobrar(actual: Venta) {
    const usada = clave ?? crypto.randomUUID();
    setClave(usada);
    setOcupado(true);
    setAviso(null);
    fetchAutenticado("/api/pagos", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ ventaId: actual.id, idempotencyKey: usada, respuesta }),
    })
      .then(async (r) => {
        setClave(null);
        if (r.ok) {
          const pago = (await r.json()) as Pago;
          setAviso({ texto: mensajeCobro(pago), error: pago.estado === "RECHAZADO" });
        } else {
          setAviso({ texto: await problema(r, "No se pudo registrar el pago."), error: true });
        }
        await recargarVenta(actual.id);
      })
      .catch(() => setAviso({
        texto: "Se cortó la conexión. Vuelve a presionar «Cobrar»: se reintentará el mismo pago, sin cobrar dos veces.",
        error: true,
      }))
      .finally(() => setOcupado(false));
  }

  function accionPago(actual: Venta, pago: Pago, accion: "aprobar" | "rechazar" | "cancelar") {
    void ejecutar(async () => {
      const r = accion === "cancelar"
        ? await fetchAutenticado(`/api/pagos/${pago.id}/cancelar`, { method: "POST" })
        : await fetchAutenticado(`/api/pagos/${pago.id}/resolver`, {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ resultado: accion === "aprobar" ? "APROBADO" : "RECHAZADO" }),
        });
      if (r.ok) {
        const actualizado = (await r.json()) as Pago;
        setAviso({ texto: mensajeCobro(actualizado), error: actualizado.estado === "RECHAZADO" });
      } else {
        setAviso({ texto: await problema(r, "No se pudo actualizar el pago."), error: true });
      }
      await recargarVenta(actual.id);
    });
  }

  function anular(actual: Venta) {
    if (!window.confirm(`¿Anular la venta ${actual.codigo}? Los productos vuelven a quedar disponibles.`)) return;
    void ejecutar(async () => {
      const r = await fetchAutenticado(`/api/ventas/${actual.id}/anular`, { method: "POST" });
      if (!r.ok) return setAviso({ texto: await problema(r, "No se pudo anular la venta."), error: true });
      setVenta((await r.json()) as Venta);
      setAviso({ texto: `${actual.codigo} se anuló y su stock volvió a estar disponible.`, error: false });
      setRecargas((n) => n + 1);
    });
  }

  if (sesion.estado !== "autenticado") {
    return <main className="flex flex-1 items-center justify-center p-8 text-slate-500" aria-busy="true">Cargando…</main>;
  }

  if (!puedeVender) {
    return (
      <main className="mx-auto w-full max-w-4xl flex-1 px-5 py-10">
        <p className="text-slate-700">El punto de venta es para vendedores, supervisión y administración.</p>
        <Link href="/panel" className="mt-4 inline-block text-teal-700 underline">Volver al panel</Link>
      </main>
    );
  }

  const enCurso = venta?.pagos.find(pagoEnCurso);

  return (
    <main className="mx-auto w-full max-w-6xl flex-1 px-5 py-8 sm:py-12">
      <div className="print:hidden">
        <Link href="/panel" className="text-sm font-medium text-teal-700 hover:underline">← Volver al panel</Link>
        <div className="mt-2 flex flex-wrap items-end justify-between gap-3">
          <div>
            <h1 className="text-2xl font-bold text-[#12304A] sm:text-3xl">Punto de venta</h1>
            <p className="mt-1 text-slate-600">Venta en el mesón: el stock se aparta al registrar y sale al cobrar.</p>
          </div>
          {dispositivos && dispositivos.length > 0 && (
            <label className="flex flex-col text-xs font-medium text-slate-600">
              POS
              <select value={posId ?? ""} disabled={ocupado || carrito.length > 0 || venta?.estado === "PENDIENTE_PAGO"}
                onChange={(e) => { setPosId(Number(e.target.value)); setVenta(null); setResultados(null); }}
                className="mt-1 rounded-lg border border-slate-300 bg-white px-2 py-2 text-sm text-slate-900">
                {dispositivos.map((d) => <option key={d.id} value={d.id}>{d.nombre} · {d.ubicacion.nombre}</option>)}
              </select>
            </label>
          )}
        </div>
        {dispositivos && dispositivos.length === 0 && (
          <p className="mt-4 text-red-700">No hay puntos de venta activos.</p>
        )}
        <p role="status" aria-live="polite" className={`mt-4 min-h-5 text-sm ${aviso?.error ? "text-red-700" : "text-emerald-700"}`}>{aviso?.texto}</p>
      </div>

      {venta ? (
        <section aria-label={`Venta ${venta.codigo}`} className="mt-2">
          {venta.estado === "CONFIRMADA" ? (
            <Comprobante venta={venta} />
          ) : (
            <ResumenVenta venta={venta} />
          )}

          {venta.estado === "PENDIENTE_PAGO" && (
            <div className="mt-4 rounded-xl bg-amber-50 p-4 print:hidden">
              {enCurso ? (
                <>
                  <p className="text-sm text-slate-800">
                    El pago {enCurso.codigo} está {NOMBRE_ESTADO_PAGO[enCurso.estado].toLowerCase()}: el stock sigue apartado.
                  </p>
                  <div className="mt-3 flex flex-wrap items-center gap-2">
                    <span className="text-xs font-medium text-slate-600">Simular la respuesta de la pasarela:</span>
                    <button type="button" disabled={ocupado} onClick={() => accionPago(venta, enCurso, "aprobar")}
                      className="rounded-lg bg-teal-700 px-3 py-2 text-sm font-semibold text-white hover:bg-teal-800 disabled:opacity-60">Llegó aprobado</button>
                    <button type="button" disabled={ocupado} onClick={() => accionPago(venta, enCurso, "rechazar")}
                      className="rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-60">Llegó rechazado</button>
                    <button type="button" disabled={ocupado} onClick={() => accionPago(venta, enCurso, "cancelar")}
                      className="rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-60">Cancelar este pago</button>
                  </div>
                </>
              ) : (
                <div className="flex flex-wrap items-end gap-2">
                  <label className="flex min-w-0 flex-col text-xs font-medium text-slate-600">
                    Respuesta simulada de la pasarela
                    <select value={respuesta} disabled={ocupado} onChange={(e) => setRespuesta(e.target.value as RespuestaSimulada)}
                      className="mt-1 rounded-lg border border-slate-300 bg-white px-2 py-2 text-sm text-slate-900">
                      {OPCIONES_SIMULADOR.map((o) => <option key={o.valor} value={o.valor}>{o.texto}</option>)}
                    </select>
                  </label>
                  <button type="button" disabled={ocupado} onClick={() => cobrar(venta)}
                    className="rounded-lg bg-teal-700 px-4 py-2 text-sm font-semibold text-white hover:bg-teal-800 disabled:opacity-60">
                    {clave ? "Reintentar cobro" : `Cobrar ${pesos(venta.total)}`}
                  </button>
                  <button type="button" disabled={ocupado} onClick={() => anular(venta)}
                    className="ml-auto rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-60">
                    Anular venta
                  </button>
                </div>
              )}
              <p className="mt-2 text-xs text-slate-500">Simulador académico: no se cobra dinero real ni se conecta a una pasarela.</p>
            </div>
          )}

          {venta.estado !== "PENDIENTE_PAGO" && (
            <div className="mt-4 flex flex-wrap gap-2 print:hidden">
              {venta.estado === "CONFIRMADA" && (
                <button type="button" onClick={() => window.print()}
                  className="rounded-lg border border-slate-300 bg-white px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50">
                  Imprimir comprobante
                </button>
              )}
              <button type="button" onClick={() => { setVenta(null); setAviso(null); }}
                className="rounded-lg bg-[#12304A] px-4 py-2 text-sm font-semibold text-white hover:bg-[#0d2438]">
                Nueva venta
              </button>
            </div>
          )}
        </section>
      ) : (
        <div className="mt-2 grid gap-6 lg:grid-cols-[1fr_1.1fr]">
          <section aria-labelledby="titulo-buscar">
            <h2 id="titulo-buscar" className="text-lg font-semibold text-[#12304A]">Buscar producto</h2>
            <form onSubmit={buscar} className="mt-2 flex gap-2">
              <input value={texto} onChange={(e) => setTexto(e.target.value)} placeholder="Nombre o SKU" aria-label="Nombre o SKU"
                className="min-w-0 flex-1 rounded-lg border border-slate-300 bg-white px-3 py-2 text-slate-900" />
              <button type="submit" disabled={ocupado || !pos}
                className="rounded-lg bg-[#12304A] px-4 py-2 text-sm font-semibold text-white hover:bg-[#0d2438] disabled:opacity-60">Buscar</button>
            </form>
            <ul className="mt-3 space-y-2" aria-label="Resultados">
              {resultados?.map((s) => (
                <li key={s.id} className="flex items-center gap-3 rounded-lg border border-slate-200 bg-white p-3">
                  <div className="min-w-0 flex-1">
                    <p className="font-medium text-slate-900">{s.producto.nombre}</p>
                    <p className="font-mono text-xs text-slate-500">{s.producto.sku}</p>
                  </div>
                  <p className="text-right text-sm">
                    <span className={`block font-semibold tabular-nums ${s.disponible > 0 ? "text-slate-900" : "text-red-700"}`}>{s.disponible}</span>
                    <span className="text-xs text-slate-500">disponibles</span>
                  </p>
                  <button type="button" disabled={ocupado || s.disponible === 0 || !s.producto.activo} onClick={() => void ejecutar(() => agregar(s))}
                    className="rounded-lg border border-teal-600 px-3 py-2 text-sm font-medium text-teal-800 hover:bg-teal-50 disabled:border-slate-200 disabled:text-slate-400">
                    Agregar
                  </button>
                </li>
              ))}
              {resultados && resultados.length === 0 && (
                <li className="rounded-lg border border-dashed border-slate-300 p-4 text-center text-sm text-slate-500">
                  No hay productos con ese nombre o SKU en {pos?.ubicacion.nombre}.
                </li>
              )}
            </ul>
          </section>

          <section aria-labelledby="titulo-venta" className="rounded-xl border border-slate-200 bg-white p-4 sm:p-5">
            <h2 id="titulo-venta" className="text-lg font-semibold text-[#12304A]">Venta</h2>
            {carrito.length === 0 ? (
              <p className="mt-2 text-sm text-slate-500">Busca un producto y agrégalo.</p>
            ) : (
              <ul className="mt-2 divide-y divide-slate-100" aria-label="Productos de la venta">
                {carrito.map((l) => (
                  <li key={l.producto.id} className="py-3">
                    <div className="flex items-start gap-3">
                      <div className="min-w-0 flex-1">
                        <p className="font-medium text-slate-900">{l.producto.nombre}</p>
                        <p className="text-xs text-slate-500">{pesos(l.precio)} c/u</p>
                      </div>
                      <p className="font-semibold tabular-nums">{pesos(l.precio * (l.producto.serializado ? l.series.length : l.cantidad))}</p>
                    </div>
                    {l.producto.serializado ? (
                      <fieldset className="mt-2">
                        <legend className="text-xs font-medium text-slate-600">Unidad que se entrega (N.º de serie)</legend>
                        <div className="mt-1 flex flex-wrap gap-2">
                          {l.unidades.map((u) => (
                            <label key={u.id} className="flex items-center gap-1 rounded-md border border-slate-200 px-2 py-1 font-mono text-xs">
                              <input type="checkbox" checked={l.series.includes(u.numeroSerie)} onChange={() => alternarSerie(l.producto.id, u.numeroSerie)} />
                              {u.numeroSerie}
                            </label>
                          ))}
                        </div>
                      </fieldset>
                    ) : (
                      <div className="mt-2 flex items-center gap-2">
                        <button type="button" aria-label={`Quitar una unidad de ${l.producto.nombre}`} onClick={() => cambiarCantidad(l.producto.id, l.cantidad - 1)}
                          className="h-9 w-9 rounded-lg border border-slate-300 text-lg">−</button>
                        <span className="w-8 text-center font-semibold tabular-nums" aria-label="Cantidad">{l.cantidad}</span>
                        <button type="button" aria-label={`Agregar una unidad de ${l.producto.nombre}`} onClick={() => cambiarCantidad(l.producto.id, l.cantidad + 1)}
                          disabled={l.cantidad >= l.disponible} className="h-9 w-9 rounded-lg border border-slate-300 text-lg disabled:opacity-40">+</button>
                        <span className="text-xs text-slate-500">de {l.disponible} disponibles</span>
                      </div>
                    )}
                    <button type="button" onClick={() => quitar(l.producto.id)} className="mt-2 text-xs font-medium text-red-700 hover:underline">Quitar</button>
                  </li>
                ))}
              </ul>
            )}
            <div className="mt-3 flex items-center justify-between border-t border-slate-200 pt-3">
              <span className="text-sm text-slate-600">Total</span>
              <span className="text-2xl font-bold tabular-nums text-slate-900">{pesos(totalEstimado)}</span>
            </div>
            <button type="button" disabled={ocupado || !carritoValido} onClick={registrar}
              className="mt-3 w-full rounded-lg bg-teal-700 px-4 py-3 font-semibold text-white hover:bg-teal-800 disabled:opacity-50">
              Registrar venta y cobrar
            </button>
          </section>
        </div>
      )}

      {recientes.length > 0 && (
        <section aria-labelledby="titulo-recientes" className="mt-10 print:hidden">
          <h2 id="titulo-recientes" className="text-lg font-semibold text-[#12304A]">Últimas ventas de este POS</h2>
          <ul className="mt-2 divide-y divide-slate-100 rounded-xl border border-slate-200 bg-white">
            {recientes.map((v) => (
              <li key={v.id}>
                <button type="button" onClick={() => { setVenta(v); setAviso(null); setClave(null); }}
                  className="flex w-full flex-wrap items-center gap-3 px-4 py-3 text-left hover:bg-slate-50">
                  <span className="font-mono text-sm font-semibold">{v.codigo}</span>
                  <span className={`rounded-full px-2 py-0.5 text-xs font-medium ${COLOR_ESTADO_VENTA[v.estado]}`}>{NOMBRE_ESTADO_VENTA[v.estado]}</span>
                  <span className="text-xs text-slate-500">{fechaHora(v.creadoEn)} · {v.vendedor}</span>
                  <span className="ml-auto font-semibold tabular-nums">{pesos(v.total)}</span>
                </button>
              </li>
            ))}
          </ul>
        </section>
      )}
    </main>
  );
}

function mensajeCobro(pago: Pago): string {
  switch (pago.estado) {
    case "APROBADO":
      return `Pago ${pago.codigo} aprobado: la venta quedó pagada.`;
    case "RECHAZADO":
      return `El pago ${pago.codigo} fue rechazado. El stock sigue apartado: se puede cobrar de nuevo o anular la venta.`;
    case "PENDIENTE":
      return `El pago ${pago.codigo} quedó pendiente: la pasarela confirmará después.`;
    case "POR_VERIFICAR":
      return `La pasarela no respondió: el pago ${pago.codigo} queda por verificar y no se cobrará dos veces.`;
    case "CANCELADO":
      return `El pago ${pago.codigo} se canceló. Se puede cobrar de nuevo.`;
  }
}

function TablaLineas({ venta }: { venta: Venta }) {
  return (
    <table className="mt-3 w-full text-sm">
      <thead>
        <tr className="border-b border-slate-200 text-left text-xs text-slate-500">
          <th className="py-2 font-medium">Producto</th>
          <th className="py-2 pl-3 text-right font-medium">Cant.</th>
          <th className="hidden py-2 pl-3 text-right font-medium sm:table-cell">Precio</th>
          <th className="py-2 pl-3 text-right font-medium">Subtotal</th>
        </tr>
      </thead>
      <tbody>
        {venta.lineas.map((l, i) => (
          <tr key={i} className="border-b border-slate-100 align-top">
            <td className="py-2">
              {l.producto.nombre}
              {l.numeroSerie && <span className="block font-mono text-xs text-indigo-800">N.º {l.numeroSerie}</span>}
            </td>
            <td className="py-2 pl-3 text-right tabular-nums">{l.cantidad}</td>
            <td className="hidden py-2 pl-3 text-right tabular-nums sm:table-cell">{pesos(l.precioUnitario)}</td>
            <td className="py-2 pl-3 text-right tabular-nums">{pesos(l.subtotal)}</td>
          </tr>
        ))}
      </tbody>
      <tfoot>
        <tr>
          <td colSpan={2} className="pt-3 font-semibold sm:hidden">Total</td>
          <td colSpan={3} className="hidden pt-3 font-semibold sm:table-cell">Total</td>
          <td className="pt-3 text-right text-xl font-bold tabular-nums">{pesos(venta.total)}</td>
        </tr>
      </tfoot>
    </table>
  );
}

function ResumenVenta({ venta }: { venta: Venta }) {
  return (
    <div className="rounded-xl border border-slate-200 bg-white p-4 sm:p-5">
      <p className="flex flex-wrap items-center gap-2">
        <span className="font-mono font-semibold">{venta.codigo}</span>
        <span className={`rounded-full px-2 py-0.5 text-xs font-medium ${COLOR_ESTADO_VENTA[venta.estado]}`}>{NOMBRE_ESTADO_VENTA[venta.estado]}</span>
        <span className="text-xs text-slate-500">{fechaHora(venta.creadoEn)} · {venta.vendedor}</span>
      </p>
      <TablaLineas venta={venta} />
      {venta.pagos.length > 0 && (
        <ul className="mt-3 space-y-1 text-sm" aria-label="Pagos">
          {venta.pagos.map((p) => (
            <li key={p.id} className="flex flex-wrap items-center gap-2">
              <span className="font-mono text-xs">{p.codigo}</span>
              <span className={`rounded-full px-2 py-0.5 text-xs font-medium ${COLOR_ESTADO_PAGO[p.estado]}`}>{NOMBRE_ESTADO_PAGO[p.estado]}</span>
              <span className="text-xs text-slate-500">{fechaHora(p.creadoEn)}</span>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

/** Comprobante interno de una venta pagada, con estilo para imprimir. */
function Comprobante({ venta }: { venta: Venta }) {
  const aprobado = venta.pagos.find((p) => p.estado === "APROBADO");
  return (
    <article className="mx-auto max-w-md rounded-xl border border-slate-300 bg-white p-6 print:max-w-none print:border-0 print:p-0" aria-label="Comprobante interno">
      <header className="border-b border-dashed border-slate-300 pb-3 text-center">
        <p className="text-xs font-semibold uppercase tracking-wider text-teal-700">NEXUS STOCK 360</p>
        <h2 className="mt-1 text-lg font-bold text-[#12304A]">Comprobante interno de venta</h2>
        <p className="font-mono text-xl font-semibold">{venta.codigo}</p>
      </header>
      <dl className="mt-3 grid grid-cols-[auto_1fr] gap-x-3 gap-y-1 text-sm">
        <dt className="text-slate-500">Fecha</dt><dd>{fechaHora(venta.creadoEn)}</dd>
        <dt className="text-slate-500">Vendedor</dt><dd>{venta.vendedor}</dd>
        {venta.dispositivo && (<><dt className="text-slate-500">POS</dt><dd>{venta.dispositivo}</dd></>)}
        {venta.ubicacion && (<><dt className="text-slate-500">Tienda</dt><dd>{venta.ubicacion}</dd></>)}
        <dt className="text-slate-500">Pago</dt>
        <dd>{aprobado ? `${aprobado.codigo} · aprobado (simulado)` : NOMBRE_ESTADO_VENTA[venta.estado]}</dd>
      </dl>
      <TablaLineas venta={venta} />
      <p className="mt-4 border-t border-dashed border-slate-300 pt-3 text-center text-xs text-slate-500">
        Documento interno de la tienda. No es una boleta ni una factura.
      </p>
    </article>
  );
}
