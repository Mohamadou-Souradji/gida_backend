package com.gidajari.repository;

import com.gidajari.entity.Reclamation;
import com.gidajari.entity.enums.ReclamationStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface ReclamationRepository extends JpaRepository<Reclamation, String> {
    List<Reclamation> findByEscrowTransactionIdOrderByCreatedAtDesc(String escrowTransactionId);
    List<Reclamation> findByJalonIdAndStatutIn(String jalonId, Collection<ReclamationStatus> statuts);
    List<Reclamation> findByStatutInOrderByCreatedAtAsc(Collection<ReclamationStatus> statuts);
    long countByStatutIn(Collection<ReclamationStatus> statuts);
}
