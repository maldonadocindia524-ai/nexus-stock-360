-- =============================================================================
-- V10 · Detalle del pedido web (Sprint 3, HU-05)
-- =============================================================================

-- Qué se compró y a qué precio. El precio se copia del producto al crear el pedido:
-- si el catálogo cambia después, el pedido conserva el precio que vio el cliente.
-- Las reservas (reserva_stock) dicen de qué ubicación y qué unidades se apartaron.
CREATE TABLE detalle_pedido (
    detalle_pedido_id  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    pedido_id          BIGINT        NOT NULL REFERENCES pedido (pedido_id),
    producto_id        BIGINT        NOT NULL REFERENCES producto (producto_id),
    cantidad           INTEGER       NOT NULL CHECK (cantidad > 0),
    precio_unitario    NUMERIC(12,2) NOT NULL CHECK (precio_unitario >= 0),
    CONSTRAINT uq_detalle_pedido_producto UNIQUE (pedido_id, producto_id)
);

CREATE INDEX ix_detalle_pedido_producto ON detalle_pedido (producto_id);

COMMENT ON TABLE detalle_pedido IS 'Productos de un pedido web con el precio vigente al comprar.';
