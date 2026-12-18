package com.gidajari.dto;

import com.gidajari.entity.EscrowMilestone;
import com.gidajari.entity.EscrowTransaction;
import com.gidajari.entity.Jalon;
import com.gidajari.entity.enums.EscrowStatus;
import com.gidajari.entity.enums.JalonStatus;

import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Vue d'un chantier pour l'ecran "Chantier" (B6) : statuts en mots simples, etapes en cartes
 * (RG-27), compteurs qui ne comptent que l'argent reellement depose ou simule (RG-23).
 */
public final class Chantiers {

    private Chantiers() {
    }

    /** Statut du chantier (B6). */
    public enum StatutChantier { EN_ATTENTE_DU_DEPOT, EN_COURS, EN_RECLAMATION, TERMINE, ANNULE }

    /** Statut d'une etape (B6). */
    public enum StatutEtape { A_VENIR, ARGENT_SECURISE, PREUVE_ENVOYEE, CORRECTION_DEMANDEE, VALIDEE, VERSEE, EN_RECLAMATION, ANNULEE }

    private static final Set<EscrowStatus> ANNULES = Set.of(EscrowStatus.REFUNDED, EscrowStatus.RESOLVED_CLIENT);

    public record Etape(String id, int numero, String libelle, long montantFcfa, Integer dureeJours,
                        StatutEtape statut, boolean argentSecurise, boolean depotSimule,
                        Long commissionFcfa, Long montantNetFcfa, long rembourseFcfa, boolean versementEnAttente,
                        String preuvePhotoUrls, Double latitude, Double longitude, String commentaireClient,
                        java.time.Instant soumisLe, java.time.Instant valideLe,
                        boolean avance, long avanceRembourseeFcfa, long aDeposerFcfa) {}

    public record ChantierVue(String id, String projetId, String projetTitre, String lieu,
                              Fiches.Personne client, Fiches.Personne prestataire, Fiches.Personne ingenieurSuivi,
                              String monRole, StatutChantier statut, String delai,
                              long montantTotalFcfa, long montantDeposeFcfa, long montantVerseFcfa,
                              long montantRembourseFcfa, long montantADeposerFcfa,
                              List<Etape> etapes, String conversationId,
                              boolean modeDemonstration, String bandeau, boolean simulationPossible,
                              boolean paiementActif, String devisId, java.time.Instant createdAt,
                              String contratId, String contratStatut, long avanceFcfa, int avancementPct,
                              String gardeDesFonds, java.time.Instant receptionneLe) {}

    /** PA-02 : libelle de la garde des fonds, le meme sur tous les ecrans d'argent. */
    public static final String GARDE = "Fonds gardés chez un établissement agréé, sur un compte séparé de nos fonds.";

    /** Avancement du chantier : part du montant des etapes validees (hors avance). */
    public static int avancement(EscrowTransaction t) {
        long total = 0, fait = 0;
        for (EscrowMilestone m : t.getMilestones()) {
            if (m.isAvance() || m.getJalon() == null || m.getJalon().getStatut() == JalonStatus.ANNULE) {
                continue;
            }
            long v = m.getMontantFcfa() == null ? 0 : m.getMontantFcfa();
            total += v;
            if (m.getJalon().getStatut() == JalonStatus.VALIDE) {
                fait += v;
            }
        }
        return total == 0 ? 0 : (int) Math.round(fait * 100.0 / total);
    }

    public static StatutEtape statutEtape(EscrowMilestone m) {
        Jalon j = m.getJalon();
        JalonStatus s = j.getStatut();
        if (s == JalonStatus.ANNULE) {
            return StatutEtape.ANNULEE;
        }
        if (s == JalonStatus.LITIGE) {
            return StatutEtape.EN_RECLAMATION;
        }
        if (m.isLibere()) {
            return StatutEtape.VERSEE;
        }
        if (s == JalonStatus.VALIDE) {
            return StatutEtape.VALIDEE;
        }
        if (s == JalonStatus.SOUMIS) {
            return StatutEtape.PREUVE_ENVOYEE;
        }
        if (s == JalonStatus.REJETE) {
            return StatutEtape.CORRECTION_DEMANDEE;
        }
        return m.isDepose() ? StatutEtape.ARGENT_SECURISE : StatutEtape.A_VENIR;
    }

    public static StatutChantier statut(EscrowTransaction t) {
        if (ANNULES.contains(t.getStatut())) {
            return StatutChantier.ANNULE;
        }
        if (t.getStatut() == EscrowStatus.COMPLETED || t.getStatut() == EscrowStatus.RESOLVED_PROVIDER) {
            return StatutChantier.TERMINE;
        }
        boolean reclamation = t.getStatut() == EscrowStatus.DISPUTED || t.getMilestones().stream()
                .anyMatch(m -> m.getJalon() != null && m.getJalon().getStatut() == JalonStatus.LITIGE);
        if (reclamation) {
            return StatutChantier.EN_RECLAMATION;
        }
        return t.getMilestones().stream().anyMatch(EscrowMilestone::isDepose)
                ? StatutChantier.EN_COURS : StatutChantier.EN_ATTENTE_DU_DEPOT;
    }

    public static List<Etape> etapes(EscrowTransaction t) {
        return t.getMilestones().stream()
                .filter(m -> m.getJalon() != null)
                .sorted(Comparator.comparing(m -> m.getJalon().getOrdre()))
                .map(m -> {
                    Jalon j = m.getJalon();
                    return new Etape(j.getId(), j.getOrdre(), j.getLibelle(), m.getMontantFcfa(), j.getDureeJours(),
                            statutEtape(m), m.isDepose(), m.isDepotSimule(), m.getCommissionFcfa(), m.getMontantNetFcfa(),
                            m.getRembourseFcfa() != null ? m.getRembourseFcfa() : 0L, m.isVersementEnAttente(),
                            j.getPreuvePhotoUrls(), j.getLatitude(), j.getLongitude(), j.getCommentaireClient(),
                            j.getSoumisLe(), j.getValideLe(), m.isAvance(),
                            m.getAvanceRembourseeFcfa() != null ? m.getAvanceRembourseeFcfa() : 0L, m.aVerserFcfa());
                })
                .toList();
    }
}
