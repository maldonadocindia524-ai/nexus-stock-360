-- =============================================================================
-- V11 · Ventas presenciales anulables (Sprint 4, HU-09)
-- =============================================================================

-- Una venta del POS nace pendiente de pago con su detalle y sus unidades apartadas. Si se anula
-- antes de pagarse, sus líneas dejan de estar vigentes pero se conservan (trazabilidad).
ALTER TABLE detalle_venta ADD COLUMN vigente BOOLEAN NOT NULL DEFAULT TRUE;

-- Una unidad serializada se vende una sola vez entre las líneas vigentes: una venta anulada
-- devuelve su número de serie para que otra venta lo use.
ALTER TABLE detalle_venta DROP CONSTRAINT detalle_venta_unidad_id_key;
CREATE UNIQUE INDEX ux_detalle_venta_unidad_vigente ON detalle_venta (unidad_id) WHERE vigente;

COMMENT ON COLUMN detalle_venta.vigente IS 'FALSE si la venta se anuló antes de pagarse; la línea se conserva como historial.';
COMMENT ON COLUMN detalle_venta.unidad_id IS 'Número de serie vendido; único entre las líneas vigentes porque una unidad solo puede venderse una vez.';
