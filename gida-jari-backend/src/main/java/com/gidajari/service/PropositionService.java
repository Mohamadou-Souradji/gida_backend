package com.gidajari.service;

import com.gidajari.dto.Fiches;
import com.gidajari.dto.Requetes.PropositionRequest;
import com.gidajari.entity.*;
import com.gidajari.entity.enums.KycLevel;
import com.gidajari.entity.enums.ProjetStatus;
import com.gidajari.entity.enums.PropositionEtudeStatus;
import com.gidajari.repository.EscrowTransactionRepository;
import com.gidajari.repository.IngenieurArchitecteRepository;
import com.gidajari.repository.ProjetRepository;
import com.gidajari.repository.PropositionEtudeRepository;
import com.gidajari.service.exception.AccesRefuseException;
import com.gidajari.service.exception.RessourceIntrouvableException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;

/**
 * Propositions d'etudes des ingenieurs et architectes (RG-19, RG-20, correction de AN-10) : memes
 * regles que le devis, avec des phases ; montant par phase, total et delai visibles ; "Accepter" /
 * "Refuser" avec notification a l'ingenieur ; double envoi bloque. Une phase "Suivi de chantier"
 * acceptee rattache l'ingenieur au chantier : il donne un avis, seul le client valide (D-07).
 */
@Service
@RequiredArgsConstructor
public class PropositionService {

    private final PropositionEtudeRepository propositionRepository;
    private final IngenieurArchitecteRepository expertRepository;
    private final ProjetRepository projetRepository;
    private final EscrowTransactionRepository escrowTransactionRepository;
    private final EscrowService escrowService;
    private final NotificationService notificationService;
    private final KYCService kycService;

    /** Cree une proposition (brouillon). Meme cleEnvoi = meme proposition (RG-20). */
    @Transactional
    public PropositionEtude creer(String expertId, PropositionRequest req) {
        if (req.cleEnvoi() != null && !req.cleEnvoi().isBlank()) {
            var deja = propositionRepository.findByCleEnvoi(req.cleEnvoi());
            if (deja.isPresent()) {
                if (!deja.get().getExpert().getId().equals(expertId)) {
                    throw new IllegalArgumentException("Clé d'envoi déjà utilisée");
                }
                return deja.get();
            }
        }
        IngenieurArchitecte expert = expertRepository.findById(expertId)
                .orElseThrow(() -> new RessourceIntrouvableException("Expert introuvable"));
        Projet projet = projetRepository.findById(req.projetId())
                .orElseThrow(() -> new RessourceIntrouvableException("Projet introuvable"));
        if (!EnumSet.of(ProjetStatus.PUBLIE, ProjetStatus.PRESTATAIRE_CHOISI).contains(projet.getStatut())) {
            throw new IllegalStateException("Ce projet ne reçoit pas de proposition");
        }
        PropositionEtude p = new PropositionEtude();
        p.setExpert(expert);
        p.setProjet(projet);
        p.setTitre(req.titre());
        p.setDescription(req.description());
        p.setDelai(req.delai());
        p.setCleEnvoi(req.cleEnvoi() != null && !req.cleEnvoi().isBlank() ? req.cleEnvoi() : null);
        p.setStatut(PropositionEtudeStatus.BROUILLON);
        int ordre = 0;
        long total = 0;
        for (var phaseReq : req.phases()) {
            PhaseEtude phase = new PhaseEtude();
            phase.setProposition(p);
            phase.setOrdre(++ordre);
            phase.setLibelle(phaseReq.libelle());
            phase.setDescription(phaseReq.description());
            phase.setMontantFcfa(phaseReq.montantFcfa());
            phase.setDureeJours(phaseReq.dureeJours());
            p.getPhases().add(phase);
            total += phaseReq.montantFcfa();
        }
        p.setMontantTotalFcfa(total);
        return propositionRepository.save(p);
    }

    /**
     * Envoie la proposition au client. Un second appui renvoie la meme proposition sans doublon ni
     * seconde notification (RG-20). Une proposition deja envoyee par le meme ingenieur sur le meme
     * projet est remplacee (une seule active, RG-15).
     */
    @Transactional
    public PropositionEtude envoyer(String id, User expert) {
        PropositionEtude p = getProposition(id);
        if (!p.getExpert().getId().equals(expert.getId())) {
            throw new AccesRefuseException("Cette proposition appartient à un autre ingénieur");
        }
        if (p.getStatut() == PropositionEtudeStatus.ENVOYEE) {
            return p;
        }
        if (p.getStatut() != PropositionEtudeStatus.BROUILLON) {
            throw new IllegalStateException("Proposition déjà traitée");
        }
        kycService.exigerNiveau(p.getExpert(), KycLevel.NIVEAU_2_IDENTITE_DECLAREE);
        for (PropositionEtude ancienne : propositionRepository.findByProjetIdAndExpertIdAndStatutIn(
                p.getProjet().getId(), expert.getId(), EnumSet.of(PropositionEtudeStatus.ENVOYEE))) {
            ancienne.setStatut(PropositionEtudeStatus.REMPLACEE);
            propositionRepository.save(ancienne);
        }
        p.setStatut(PropositionEtudeStatus.ENVOYEE);
        p.setEnvoyeeLe(Instant.now());
        // C7 "Nouvelle proposition d'etudes"
        notificationService.notifier(p.getProjet().getClient(), "Nouvelle proposition d'études",
                Fiches.nom(p.getExpert()) + ", " + metier(p.getExpert()) + ", vous propose une étude pour "
                        + p.getProjet().getTitre() + ".", "/propositions/" + p.getId());
        return propositionRepository.save(p);
    }

    @Transactional
    public PropositionEtude retirer(String id, User expert) {
        PropositionEtude p = getProposition(id);
        if (!p.getExpert().getId().equals(expert.getId())) {
            throw new AccesRefuseException("Cette proposition appartient à un autre ingénieur");
        }
        if (!EnumSet.of(PropositionEtudeStatus.BROUILLON, PropositionEtudeStatus.ENVOYEE).contains(p.getStatut())) {
            throw new IllegalStateException("Cette proposition ne peut plus être retirée");
        }
        p.setStatut(PropositionEtudeStatus.RETIREE);
        return propositionRepository.save(p);
    }

    /** "Accepter" / "Refuser" cote client, avec notification a l'ingenieur (AN-10, AN-14). */
    @Transactional
    public PropositionEtude decider(String id, User client, String decision) {
        PropositionEtude p = getProposition(id);
        if (!p.getProjet().getClient().getId().equals(client.getId())) {
            throw new AccesRefuseException("Cette proposition concerne le projet d'un autre client");
        }
        if (p.getStatut() != PropositionEtudeStatus.ENVOYEE) {
            throw new IllegalStateException("Cette proposition a déjà une réponse");
        }
        String titre = p.getProjet().getTitre();
        switch (decision) {
            case "accepter" -> {
                p.setStatut(PropositionEtudeStatus.ACCEPTEE);
                notificationService.notifier(p.getExpert(), "Proposition acceptée",
                        "Bonne nouvelle : votre proposition d'études pour " + titre + " est acceptée.",
                        "/propositions/" + p.getId());
            }
            case "refuser" -> {
                p.setStatut(PropositionEtudeStatus.REFUSEE);
                notificationService.notifier(p.getExpert(), "Proposition non retenue",
                        "Le client n'a pas retenu votre proposition d'études pour " + titre + ". Merci pour votre réponse.",
                        "/propositions/" + p.getId());
            }
            default -> throw new IllegalArgumentException("Décision attendue : accepter ou refuser");
        }
        p.setDecideLe(Instant.now());
        PropositionEtude saved = propositionRepository.save(p);
        if (saved.getStatut() == PropositionEtudeStatus.ACCEPTEE) {
            rattacherIngenieurSuivi(saved.getProjet());
        }
        return saved;
    }

    /**
     * D-07 : si une proposition acceptee du projet contient une phase "Suivi de chantier" et qu'un
     * chantier existe, l'ingenieur y est rattache (il voit le chantier et donne un avis). Appele
     * aussi a la creation du chantier, quand la proposition a ete acceptee avant.
     */
    @Transactional
    public void rattacherIngenieurSuivi(Projet projet) {
        var chantier = escrowService.sequestreActif(projet.getId())
                .or(() -> escrowService.dernierSequestre(projet.getId()));
        if (chantier.isEmpty() || chantier.get().getIngenieurSuivi() != null) {
            return;
        }
        propositionRepository.findByProjetIdAndStatut(projet.getId(), PropositionEtudeStatus.ACCEPTEE).stream()
                .filter(PropositionService::contientSuivi)
                .findFirst()
                .ifPresent(p -> {
                    EscrowTransaction t = chantier.get();
                    t.setIngenieurSuivi(p.getExpert());
                    escrowTransactionRepository.save(t);
                    notificationService.notifier(p.getExpert(), "Suivi de chantier",
                            "Vous suivez le chantier " + projet.getTitre() + " : vous donnerez votre avis sur chaque étape.",
                            "/chantiers/" + t.getId());
                });
    }

    static boolean contientSuivi(PropositionEtude p) {
        return p.getPhases().stream().anyMatch(ph -> {
            String l = ph.getLibelle() == null ? "" : Normalizer.normalize(ph.getLibelle(), Normalizer.Form.NFD)
                    .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
            return l.contains("suivi");
        });
    }

    public List<PropositionEtude> recuesParLeClient(String clientId) {
        return propositionRepository.findByProjet_Client_IdOrderByCreatedAtDesc(clientId).stream()
                .filter(p -> EnumSet.of(PropositionEtudeStatus.ENVOYEE, PropositionEtudeStatus.ACCEPTEE,
                        PropositionEtudeStatus.REFUSEE).contains(p.getStatut()))
                .toList();
    }

    public PropositionEtude getProposition(String id) {
        return propositionRepository.findById(id)
                .orElseThrow(() -> new RessourceIntrouvableException("Proposition introuvable"));
    }

    private static String metier(IngenieurArchitecte e) {
        String s = e.getSpecialite();
        if (s == null || s.isBlank()) {
            return "ingénieur ou architecte";
        }
        return s.trim().toLowerCase(Locale.ROOT);
    }
}
