-- =============================================================================
-- V8 · Sesiones (Sprint 2, HU-01): refresh tokens rotativos y bloqueo por intentos
-- Informe general, secciones 14.1 y 14.2.
-- =============================================================================

-- Límite de intentos de autenticación (sección 14.2): tras varios intentos
-- fallidos seguidos, la cuenta queda bloqueada durante un tiempo.
ALTER TABLE usuario
    ADD COLUMN intentos_fallidos INTEGER NOT NULL DEFAULT 0 CHECK (intentos_fallidos >= 0),
    ADD COLUMN bloqueado_hasta   TIMESTAMPTZ;

COMMENT ON COLUMN usuario.intentos_fallidos IS 'Intentos de inicio de sesión fallidos seguidos; vuelve a 0 al ingresar correctamente.';
COMMENT ON COLUMN usuario.bloqueado_hasta IS 'Si es futura, la cuenta no puede iniciar sesión hasta esa hora.';

-- Refresh token rotativo (sección 14.1): cada vez que se usa se reemplaza por
-- uno nuevo de la misma familia. Si un token ya usado vuelve a presentarse,
-- se considera robado y se revoca toda la familia (todas las sesiones derivadas).
CREATE TABLE token_renovacion (
    token_renovacion_id  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    usuario_id           BIGINT      NOT NULL REFERENCES usuario (usuario_id),
    familia              UUID        NOT NULL,
    token_hash           TEXT        NOT NULL UNIQUE,
    creado_en            TIMESTAMPTZ NOT NULL DEFAULT now(),
    expira_en            TIMESTAMPTZ NOT NULL,
    usado_en             TIMESTAMPTZ,
    revocado_en          TIMESTAMPTZ,
    CHECK (expira_en > creado_en)
);

CREATE INDEX ix_token_renovacion_familia ON token_renovacion (familia);
CREATE INDEX ix_token_renovacion_usuario ON token_renovacion (usuario_id);

COMMENT ON TABLE token_renovacion IS 'Refresh tokens rotativos. Solo se guarda el hash SHA-256: el token real vive en una cookie HttpOnly del navegador.';
COMMENT ON COLUMN token_renovacion.familia IS 'Identifica la cadena de rotaciones que nace en un mismo inicio de sesión.';
COMMENT ON COLUMN token_renovacion.usado_en IS 'Momento en que se rotó; un token usado no sirve de nuevo.';
