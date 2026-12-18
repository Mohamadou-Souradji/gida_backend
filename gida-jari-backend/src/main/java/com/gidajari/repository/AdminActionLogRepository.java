package com.gidajari.repository;

import com.gidajari.entity.AdminActionLog;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface AdminActionLogRepository extends JpaRepository<AdminActionLog, String> {
    List<AdminActionLog> findTop100ByOrderByCreatedAtDesc();
    List<AdminActionLog> findTop50ByCibleIdOrderByCreatedAtDesc(String cibleId);

    /** A10 : historique d'un utilisateur, y compris les decisions sur ses documents. */
    List<AdminActionLog> findTop50ByCibleIdInOrderByCreatedAtDesc(java.util.Collection<String> cibleIds);
}
