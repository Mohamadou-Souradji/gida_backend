package com.gidajari.repository;

import com.gidajari.entity.Contrat;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ContratRepository extends JpaRepository<Contrat, String> {
    Optional<Contrat> findByEscrowTransactionId(String escrowTransactionId);
}
