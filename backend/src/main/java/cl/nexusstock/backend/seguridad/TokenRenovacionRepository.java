package cl.nexusstock.backend.seguridad;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface TokenRenovacionRepository extends JpaRepository<TokenRenovacion, Long> {

    @EntityGraph(attributePaths = {"usuario", "usuario.rol"})
    Optional<TokenRenovacion> findByTokenHash(String tokenHash);

    /**
     * Marca el token como usado solo si nadie lo usó antes. Si dos peticiones llegan a la vez
     * con el mismo token, solo una obtiene 1; la otra obtiene 0 y se trata como reutilización.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update TokenRenovacion t set t.usadoEn = :ahora
            where t.id = :id and t.usadoEn is null and t.revocadoEn is null
            """)
    int marcarUsado(Long id, Instant ahora);

    /** Revoca todos los tokens vigentes de una familia (cierre de sesión o robo detectado). */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update TokenRenovacion t set t.revocadoEn = :ahora
            where t.familia = :familia and t.revocadoEn is null
            """)
    int revocarFamilia(UUID familia, Instant ahora);
}
