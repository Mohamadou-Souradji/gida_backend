package com.gidajari.repository;

import com.gidajari.entity.ProcesVerbal;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ProcesVerbalRepository extends JpaRepository<ProcesVerbal, String> {
    List<ProcesVerbal> findByEscrowTransactionIdOrderByCreatedAtAsc(String escrowTransactionId);

    @org.springframework.data.jpa.repository.Query(value = "select nextval('numero_document_seq')", nativeQuery = true)
    long prochainNumero();
}
