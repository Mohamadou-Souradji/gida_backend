package com.gidajari.repository;

import com.gidajari.entity.Message;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface MessageRepository extends JpaRepository<Message, String> {
    List<Message> findByConversationIdOrderByCreatedAtAsc(String conversationId);

    java.util.Optional<Message> findTopByConversationIdAndExpediteurIdOrderByCreatedAtDesc(String conversationId, String expediteurId);
    /** Pastille "Messagerie" (RG-35) : messages recus non lus, toutes conversations. */
    @org.springframework.data.jpa.repository.Query("select count(m) from Message m join m.conversation c where m.lu = false "
            + "and m.expediteur.id <> :u and (c.participantA.id = :u or c.participantB.id = :u)")
    long nonLusPour(@org.springframework.data.repository.query.Param("u") String userId);

    long countByConversationIdAndLuFalseAndExpediteurIdNot(String conversationId, String expediteurId);
}
