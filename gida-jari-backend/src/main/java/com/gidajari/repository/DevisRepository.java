package com.gidajari.repository;

import com.gidajari.entity.Devis;
import com.gidajari.entity.enums.DevisStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface DevisRepository extends JpaRepository<Devis, String> {
    List<Devis> findByProjetIdOrderByCreatedAtDesc(String projetId);
    List<Devis> findByProjetIdAndStatutIn(String projetId, Collection<DevisStatus> statuts);
    List<Devis> findByProjetIdAndPrestataireIdAndStatutIn(String projetId, String prestataireId, Collection<DevisStatus> statuts);
    List<Devis> findByProjetIdAndPrestataireIdOrderByVersionDesc(String projetId, String prestataireId);
    List<Devis> findByPrestataireIdOrderByCreatedAtDesc(String prestataireId);
    Optional<Devis> findByCleEnvoi(String cleEnvoi);
    List<Devis> findByStatutInAndValideJusquAuBefore(Collection<DevisStatus> statuts, Instant date);
    List<Devis> findByStatutAndEcheanceConfirmationBefore(DevisStatus statut, Instant date);
    long countByStatutNotIn(Collection<DevisStatus> statuts);
}
