"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useState } from "react";

import { pesos, type Opcion, type Pagina, type Producto } from "@/lib/catalogo";
import { useSesion } from "@/lib/sesion";

import { FormularioClasificacion } from "./FormularioClasificacion";
import { FormularioProducto } from "./FormularioProducto";

const TAMANO_PAGINA = 20;

type Filtros = { texto: string; categoriaId: string; marcaId: string; incluirInactivos: boolean; pagina: number };
type Edicion = { modo: "crear" } | { modo: "editar"; producto: Producto } | null;

export function Catalogo() {
  const { sesion, fetchAutenticado } = useSesion();
  const router = useRouter();
  const esAdmin = sesion.estado === "autenticado" && sesion.usuario.rol === "ADMINISTRADOR";
  const esCliente = sesion.estado === "autenticado" && sesion.usuario.rol === "CLIENTE";

  const [filtros, setFiltros] = useState<Filtros>({ texto: "", categoriaId: "", marcaId: "", incluirInactivos: false, pagina: 0 });
  const [textoBuscado, setTextoBuscado] = useState("");
  const [resultado, setResultado] = useState<Pagina<Producto> | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [categorias, setCategorias] = useState<Opcion[]>([]);
  const [marcas, setMarcas] = useState<Opcion[]>([]);
  const [edicion, setEdicion] = useState<Edicion>(null);
  const [aviso, setAviso] = useState<string | null>(null);
  const [recargas, setRecargas] = useState(0);

  useEffect(() => {
    if (sesion.estado === "anonimo") router.replace("/ingresar");
  }, [sesion.estado, router]);

  // Espera 300 ms después de la última tecla antes de buscar.
  useEffect(() => {
    const espera = setTimeout(() => setTextoBuscado(filtros.texto.trim()), 300);
    return () => clearTimeout(espera);
  }, [filtros.texto]);

  // Categorías y marcas: se vuelven a pedir cuando se crea una nueva (versionClasificaciones).
  const [versionClasificaciones, setVersionClasificaciones] = useState(0);
  const recargarClasificaciones = useCallback(() => setVersionClasificaciones((n) => n + 1), []);

  useEffect(() => {
    if (sesion.estado !== "autenticado" || esCliente) return;
    let vigente = true;
    const leer = async (ruta: string) => {
      const respuesta = await fetchAutenticado(ruta);
      return respuesta.ok ? ((await respuesta.json()) as Opcion[]) : null;
    };
    Promise.all([leer("/api/categorias"), leer("/api/marcas")])
      .then(([nuevasCategorias, nuevasMarcas]) => {
        if (!vigente) return;
        if (nuevasCategorias) setCategorias(nuevasCategorias);
        if (nuevasMarcas) setMarcas(nuevasMarcas);
      })
      .catch(() => vigente && setError("No hay conexión con el servidor."));
    return () => {
      vigente = false;
    };
  }, [sesion.estado, esCliente, fetchAutenticado, versionClasificaciones]);

  useEffect(() => {
    if (sesion.estado !== "autenticado" || esCliente) return;
    let vigente = true;
    const parametros = new URLSearchParams({ pagina: String(filtros.pagina), tamano: String(TAMANO_PAGINA) });
    if (textoBuscado) parametros.set("texto", textoBuscado);
    if (filtros.categoriaId) parametros.set("categoriaId", filtros.categoriaId);
    if (filtros.marcaId) parametros.set("marcaId", filtros.marcaId);
    if (filtros.incluirInactivos) parametros.set("incluirInactivos", "true");
    fetchAutenticado(`/api/productos?${parametros}`)
      .then(async (respuesta) => {
        if (!vigente) return;
        if (respuesta.ok) {
          setResultado((await respuesta.json()) as Pagina<Producto>);
          setError(null);
        } else {
          setError("No se pudo cargar el catálogo.");
        }
      })
      .catch(() => vigente && setError("No hay conexión con el servidor."));
    return () => {
      vigente = false;
    };
  }, [sesion.estado, esCliente, fetchAutenticado, textoBuscado, filtros.categoriaId, filtros.marcaId, filtros.incluirInactivos, filtros.pagina, recargas]);

  function cambiarFiltro<K extends keyof Filtros>(campo: K, valor: Filtros[K]) {
    setFiltros((actuales) => ({ ...actuales, [campo]: valor, pagina: campo === "pagina" ? (valor as number) : 0 }));
  }

  async function cambiarEstado(producto: Producto) {
    const accion = producto.activo ? "desactivar" : "activar";
    const respuesta = await fetchAutenticado(`/api/productos/${producto.id}/${accion}`, { method: "POST" });
    setAviso(respuesta.ok ? `«${producto.nombre}» quedó ${producto.activo ? "desactivado" : "activo"}.` : "No se pudo cambiar el estado.");
    setRecargas((n) => n + 1);
  }

  function alGuardar(producto: Producto, creado: boolean) {
    setEdicion(null);
    setAviso(`«${producto.nombre}» ${creado ? "se creó" : "se actualizó"} correctamente.`);
    setRecargas((n) => n + 1);
  }

  if (sesion.estado !== "autenticado") {
    return <main className="flex flex-1 items-center justify-center p-8 text-slate-500" aria-busy="true">Cargando…</main>;
  }

  if (esCliente) {
    return (
      <main className="mx-auto w-full max-w-4xl flex-1 px-5 py-10">
        <p className="text-slate-700">El catálogo para clientes estará en la tienda web (Sprint 5).</p>
        <Link href="/panel" className="mt-4 inline-block text-teal-700 underline">Volver al panel</Link>
      </main>
    );
  }

  const control =
    "rounded-lg border border-slate-300 bg-white px-3 py-2 text-base text-slate-900 focus:border-teal-600 focus:outline-none focus:ring-2 focus:ring-teal-600/30";

  return (
    <main className="mx-auto w-full max-w-6xl flex-1 px-5 py-8 sm:py-12">
      <Link href="/panel" className="text-sm font-medium text-teal-700 hover:underline">← Volver al panel</Link>
      <header className="mt-2 flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-[#12304A] sm:text-3xl">Catálogo</h1>
          <p className="mt-1 text-slate-600">
            {esAdmin ? "Crea, edita y desactiva productos." : "Consulta de productos activos."}
          </p>
        </div>
        {esAdmin && !edicion && (
          <button
            type="button"
            onClick={() => { setAviso(null); setEdicion({ modo: "crear" }); }}
            className="rounded-lg bg-[#12304A] px-4 py-2.5 font-semibold text-white hover:bg-[#1b4467] focus:outline-none focus:ring-2 focus:ring-teal-600 focus:ring-offset-2"
          >
            Nuevo producto
          </button>
        )}
      </header>

      <p role="status" aria-live="polite" className="mt-4 min-h-5 text-sm text-emerald-700">{aviso}</p>

      {esAdmin && edicion && (
        <FormularioProducto
          key={edicion.modo === "editar" ? edicion.producto.id : "nuevo"}
          producto={edicion.modo === "editar" ? edicion.producto : null}
          categorias={categorias}
          marcas={marcas}
          onGuardado={alGuardar}
          onCancelar={() => setEdicion(null)}
        />
      )}

      <section aria-label="Filtros" className="mt-4 grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
        <label className="flex flex-col text-sm font-medium text-slate-700">
          Buscar
          <input
            type="search"
            value={filtros.texto}
            onChange={(e) => cambiarFiltro("texto", e.target.value)}
            placeholder="Nombre o SKU"
            className={`mt-1 ${control}`}
          />
        </label>
        <label className="flex flex-col text-sm font-medium text-slate-700">
          Categoría
          <select value={filtros.categoriaId} onChange={(e) => cambiarFiltro("categoriaId", e.target.value)} className={`mt-1 ${control}`}>
            <option value="">Todas</option>
            {categorias.map((c) => <option key={c.id} value={c.id}>{c.nombre}</option>)}
          </select>
        </label>
        <label className="flex flex-col text-sm font-medium text-slate-700">
          Marca
          <select value={filtros.marcaId} onChange={(e) => cambiarFiltro("marcaId", e.target.value)} className={`mt-1 ${control}`}>
            <option value="">Todas</option>
            {marcas.map((m) => <option key={m.id} value={m.id}>{m.nombre}</option>)}
          </select>
        </label>
        {esAdmin && (
          <label className="flex items-center gap-2 self-end pb-2 text-sm text-slate-700">
            <input
              type="checkbox"
              checked={filtros.incluirInactivos}
              onChange={(e) => cambiarFiltro("incluirInactivos", e.target.checked)}
              className="h-5 w-5 accent-teal-700"
            />
            Mostrar desactivados
          </label>
        )}
      </section>

      {error && <p role="alert" className="mt-4 text-sm text-red-700">{error}</p>}

      <div className="mt-4 overflow-x-auto rounded-xl border border-slate-200 bg-white">
        <table className="w-full min-w-[720px] text-left text-sm">
          <caption className="sr-only">Productos del catálogo</caption>
          <thead className="bg-slate-50 text-slate-600">
            <tr>
              <th scope="col" className="px-4 py-2 font-medium">SKU</th>
              <th scope="col" className="px-4 py-2 font-medium">Producto</th>
              <th scope="col" className="px-4 py-2 font-medium">Categoría</th>
              <th scope="col" className="px-4 py-2 font-medium">Marca</th>
              <th scope="col" className="px-4 py-2 text-right font-medium">Precio</th>
              <th scope="col" className="px-4 py-2 font-medium">Estado</th>
              {esAdmin && <th scope="col" className="px-4 py-2 font-medium"><span className="sr-only">Acciones</span></th>}
            </tr>
          </thead>
          <tbody>
            {resultado?.contenido.map((producto) => (
              <tr key={producto.id} className={`border-t border-slate-100 ${producto.activo ? "" : "bg-slate-50 text-slate-500"}`}>
                <td className="px-4 py-2 font-mono text-xs">{producto.sku}</td>
                <td className="px-4 py-2">
                  {producto.nombre}
                  {producto.serializado && <span className="ml-2 rounded bg-indigo-50 px-1.5 py-0.5 text-xs text-indigo-800">N.º de serie</span>}
                </td>
                <td className="px-4 py-2">{producto.categoria.nombre}</td>
                <td className="px-4 py-2">{producto.marca.nombre}</td>
                <td className="px-4 py-2 text-right tabular-nums">{pesos(producto.precio)}</td>
                <td className="px-4 py-2">
                  <span className={`rounded-full px-2 py-0.5 text-xs font-medium ${producto.activo ? "bg-emerald-50 text-emerald-800" : "bg-slate-200 text-slate-700"}`}>
                    {producto.activo ? "Activo" : "Desactivado"}
                  </span>
                </td>
                {esAdmin && (
                  <td className="whitespace-nowrap px-4 py-2 text-right">
                    <button
                      type="button"
                      onClick={() => { setAviso(null); setEdicion({ modo: "editar", producto }); }}
                      className="rounded px-2 py-1 font-medium text-teal-700 hover:bg-teal-50 focus:outline-none focus:ring-2 focus:ring-teal-600"
                      aria-label={`Editar ${producto.nombre}`}
                    >
                      Editar
                    </button>
                    <button
                      type="button"
                      onClick={() => void cambiarEstado(producto)}
                      className="ml-1 rounded px-2 py-1 font-medium text-slate-700 hover:bg-slate-100 focus:outline-none focus:ring-2 focus:ring-teal-600"
                      aria-label={`${producto.activo ? "Desactivar" : "Activar"} ${producto.nombre}`}
                    >
                      {producto.activo ? "Desactivar" : "Activar"}
                    </button>
                  </td>
                )}
              </tr>
            ))}
            {resultado && resultado.contenido.length === 0 && (
              <tr><td colSpan={esAdmin ? 7 : 6} className="px-4 py-6 text-center text-slate-500">No hay productos con esos filtros.</td></tr>
            )}
            {!resultado && !error && (
              <tr><td colSpan={esAdmin ? 7 : 6} className="px-4 py-6 text-center text-slate-500">Cargando productos…</td></tr>
            )}
          </tbody>
        </table>
      </div>

      {resultado && resultado.totalPaginas > 1 && (
        <nav aria-label="Páginas" className="mt-4 flex items-center justify-between text-sm text-slate-700">
          <button
            type="button"
            disabled={resultado.pagina === 0}
            onClick={() => cambiarFiltro("pagina", resultado.pagina - 1)}
            className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 disabled:opacity-40"
          >
            Anterior
          </button>
          <span>Página {resultado.pagina + 1} de {resultado.totalPaginas} · {resultado.totalElementos} productos</span>
          <button
            type="button"
            disabled={resultado.pagina + 1 >= resultado.totalPaginas}
            onClick={() => cambiarFiltro("pagina", resultado.pagina + 1)}
            className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 disabled:opacity-40"
          >
            Siguiente
          </button>
        </nav>
      )}
      {resultado && resultado.totalPaginas <= 1 && (
        <p className="mt-3 text-sm text-slate-500">{resultado.totalElementos} productos</p>
      )}

      {esAdmin && (
        <section aria-labelledby="titulo-clasificacion" className="mt-10">
          <h2 id="titulo-clasificacion" className="text-lg font-semibold text-[#12304A]">Categorías y marcas</h2>
          <div className="mt-3 grid gap-4 sm:grid-cols-2">
            <FormularioClasificacion tipo="categoria" existentes={categorias} onCreada={recargarClasificaciones} />
            <FormularioClasificacion tipo="marca" existentes={marcas} onCreada={recargarClasificaciones} />
          </div>
        </section>
      )}
    </main>
  );
}
