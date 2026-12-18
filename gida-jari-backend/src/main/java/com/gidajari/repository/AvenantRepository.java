package com.gidajari.repository;

import com.gidajari.entity.Avenant;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AvenantRepository extends JpaRepository<Avenant, String> {
    List<Avenant> findByContratIdOrderByNumeroAsc(String contratId);
}
