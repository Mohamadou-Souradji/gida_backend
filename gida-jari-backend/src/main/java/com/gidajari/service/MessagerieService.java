package com.gidajari.service;

import com.gidajari.dto.Fiches;
import com.gidajari.entity.Conversation;
import com.gidajari.entity.Message;
import com.gidajari.entity.Projet;
import com.gidajari.entity.User;
import com.gidajari.repository.ConversationRepository;
import com.gidajari.repository.MessageRepository;
import com.gidajari.repository.ProjetRepository;
import com.gidajari.repository.UserRepository;
import com.gidajari.service.exception.AccesRefuseException;
import com.gidajari.service.exception.RessourceIntrouvableException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Messagerie interne (entites Conversation / Message, P2) : les echanges
 * restent sur la plateforme (anti-contournement, trace en cas de litige).
 *
 * Une conversation = un projet et deux personnes (RG-31) : deux chantiers d'un meme artisan avec
 * deux clients differents ont chacun leur conversation (correction de AN-04). Les echanges hors
 * projet (fiche d'un professionnel, demande de prix) ont leur propre conversation, sans projet.
 */
@Service
@RequiredArgsConstructor
public class MessagerieService {

    private final ConversationRepository conversationRepository;
    private final MessageRepository messageRepository;
    private final UserRepository userRepository;
    private final ProjetRepository projetRepository;
    private final NotificationService notificationService;

    /** Envoie un message a un utilisateur, dans la conversation du projet (ou hors projet). */
    @Transactional
    public Message ecrire(User expediteur, String destinataireId, String projetId, String contenu) {
        if (expediteur.getId().equals(destinataireId)) {
            throw new IllegalArgumentException("Impossible de s'écrire à soi-même");
        }
        User destinataire = userRepository.findById(destinataireId)
                .orElseThrow(() -> new RessourceIntrouvableException("Destinataire introuvable"));
        Projet projet = null;
        if (projetId != null && !projetId.isBlank()) {
            projet = projetRepository.findById(projetId)
                    .orElseThrow(() -> new RessourceIntrouvableException("Projet introuvable"));
        }
        Conversation c = ouvrir(expediteur, destinataire, projet);
        return ajouter(c, expediteur, contenu, true);
    }

    /**
     * Renvoie la conversation (projet, deux personnes), en la creant si besoin. Utilise par le
     * bouton "Ecrire" (RG-33) et a la creation du chantier (RG-18).
     */
    @Transactional
    public Conversation ouvrir(User a, User b, Projet projet) {
        List<Conversation> existantes = projet != null
                ? conversationRepository.findSurProjet(projet.getId(), a.getId(), b.getId())
                : conversationRepository.findHorsProjet(a.getId(), b.getId());
        if (!existantes.isEmpty()) {
            return existantes.get(0);
        }
        Conversation nouvelle = new Conversation();
        nouvelle.setParticipantA(a);
        nouvelle.setParticipantB(b);
        nouvelle.setProjet(projet);
        return conversationRepository.save(nouvelle);
    }

    /** Conversation existante (sans la creer). */
    public java.util.Optional<Conversation> trouver(User a, User b, Projet projet) {
        List<Conversation> existantes = projet != null
                ? conversationRepository.findSurProjet(projet.getId(), a.getId(), b.getId())
                : conversationRepository.findHorsProjet(a.getId(), b.getId());
        return existantes.stream().findFirst();
    }

    /** Bouton "Ecrire" : ouvre (sans envoyer de message) la conversation avec une personne. */
    @Transactional
    public Conversation ouvrir(User moi, String autreId, String projetId) {
        if (moi.getId().equals(autreId)) {
            throw new IllegalArgumentException("Impossible de s'écrire à soi-même");
        }
        User autre = userRepository.findById(autreId)
                .orElseThrow(() -> new RessourceIntrouvableException("Utilisateur introuvable"));
        Projet projet = null;
        if (projetId != null && !projetId.isBlank()) {
            projet = projetRepository.findById(projetId)
                    .orElseThrow(() -> new RessourceIntrouvableException("Projet introuvable"));
        }
        return ouvrir(moi, autre, projet);
    }

    @Transactional
    public Message repondre(String conversationId, User expediteur, String contenu) {
        Conversation c = getParticipant(conversationId, expediteur);
        return ajouter(c, expediteur, contenu, true);
    }

    /** Message ecrit par une action (demande de prix...) : notifie ou non le destinataire. */
    @Transactional
    public Message ajouterAuNomDe(Conversation c, User expediteur, String contenu, boolean notifier) {
        return ajouter(c, expediteur, contenu, notifier);
    }

    public List<Conversation> mesConversations(String userId) {
        return conversationRepository.findByParticipant(userId);
    }

    public Conversation conversation(String conversationId, User lecteur) {
        return getParticipant(conversationId, lecteur);
    }

    /** Messages d'une conversation ; marque comme lus ceux recus par le lecteur. */
    @Transactional
    public List<Message> messages(String conversationId, User lecteur) {
        getParticipant(conversationId, lecteur);
        List<Message> messages = messageRepository.findByConversationIdOrderByCreatedAtAsc(conversationId);
        messages.stream()
                .filter(m -> !m.isLu() && !m.getExpediteur().getId().equals(lecteur.getId()))
                .forEach(m -> m.setLu(true));
        return messages;
    }

    public long nonLus(String conversationId, String userId) {
        return messageRepository.countByConversationIdAndLuFalseAndExpediteurIdNot(conversationId, userId);
    }

    private Message ajouter(Conversation c, User expediteur, String contenu, boolean notifier) {
        // A8 : un double appui sur « Envoyer » ne cree ni deux messages ni deux notifications.
        java.util.Optional<Message> doublon = messageRepository
                .findTopByConversationIdAndExpediteurIdOrderByCreatedAtDesc(c.getId(), expediteur.getId())
                .filter(d -> d.getContenu() != null && d.getContenu().equals(contenu)
                        && d.getCreatedAt().isAfter(java.time.Instant.now().minusSeconds(10)));
        if (doublon.isPresent()) {
            return doublon.get();
        }
        Message m = new Message();
        m.setConversation(c);
        m.setExpediteur(expediteur);
        m.setContenu(contenu);
        Message saved = messageRepository.save(m);
        if (notifier) {
            User autre = c.autre(expediteur.getId());
            String debut = contenu.length() > 80 ? contenu.substring(0, 80) + "…" : contenu;
            // C7 "Nouveau message" : "[Nom] : [debut du message]", ouvre la conversation.
            notificationService.notifier(autre, "Nouveau message", Fiches.nom(expediteur) + " : " + debut,
                    "/messagerie/" + c.getId());
        }
        return saved;
    }

    private Conversation getParticipant(String conversationId, User user) {
        Conversation c = conversationRepository.findById(conversationId)
                .orElseThrow(() -> new RessourceIntrouvableException("Conversation introuvable"));
        if (!c.concerne(user.getId())) {
            throw new AccesRefuseException("Vous ne participez pas à cette conversation");
        }
        return c;
    }
}
