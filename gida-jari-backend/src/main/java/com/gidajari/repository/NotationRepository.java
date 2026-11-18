package com.gidajari.repository;

import com.gidajari.entity.Notation;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface NotationRepository extends JpaRepository<Notation, String> {
    List<Notation> findByNotePourIdOrderByCreatedAtDesc(String notePourId);
    long countByNotePourId(String notePourId);
    long countByNotePourIdAndMasqueFalse(String notePourId);
    List<Notation> findByNotePourIdAndMasqueFalseOrderByCreatedAtDesc(String notePourId);
    List<Notation> findByNoteParIdOrderByCreatedAtDesc(String noteParId);
    List<Notation> findAllByOrderByCreatedAtDesc();

    boolean existsByProjetIdAndNoteParIdAndNotePourId(String projetId, String noteParId, String notePourId);
}
