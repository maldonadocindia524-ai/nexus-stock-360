-- =============================================================================
-- V9 · Búsqueda del catálogo (Sprint 2, HU-02)
-- =============================================================================

-- Permite buscar sin distinguir tildes: «bateria» encuentra «Batería».
-- unaccent es una extensión de confianza: la puede crear el dueño de la base de datos.
CREATE EXTENSION IF NOT EXISTS unaccent;
