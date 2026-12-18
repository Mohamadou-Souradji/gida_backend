package com.gidajari.repository;

import com.gidajari.entity.ConditionsGenerales;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ConditionsGeneralesRepository extends JpaRepository<ConditionsGenerales, String> {
    Optional<ConditionsGenerales> findFirstByOrderByEnVigueurLeDesc();
}
