package com.gidajari.service;

import com.gidajari.dto.Fiches;
import com.gidajari.dto.Vues.AvanceEtape;
import com.gidajari.dto.Vues.AvanceVue;
import com.gidajari.dto.Vues.PlafondAvanceVue;
import com.gidajari.entity.Devis;
import com.gidajari.entity.DevisEtape;
import com.gidajari.entity.User;
import com.gidajari.entity.enums.EscrowStatus;
import com.gidajari.entity.enums.KycLevel;
import com.gidajari.repository.EscrowTransactionRepository;
import com.gidajari.repository.NotationRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * Avance de demarrage (plan du 7 decembre 2026, partie 3).
 *
 * R-07 : avance comprise entre 0 et le plafond du prestataire : 20 % (identite verifiee),
 * 25 % (documents professionnels verifies), 30 % (professionnel confirme : chantiers termines
 * et bonne note). Sans identite verifiee, pas d'avance.
 * R-08 : l'avance est decoupee en part materiaux et part main-d'oeuvre.
 * R-10 : a chaque etape payee, la part d'avance remboursee vaut avance x montant de l'etape /
 * total des etapes ; la derniere etape prend le reste, l'avance restant due finit a zero.
 */
@Service
public class AvanceService {

    private final EscrowTransactionRepository escrowTransactionRepository;
    private final NotationRepository notationRepository;
    private final int pctIdentite;
    private final int pctDocuments;
    private final int pctConfirme;
    private final int chantiersConfirme;
    private final double noteConfirme;

    public AvanceService(EscrowTransactionRepository escrowTransactionRepository,
                         NotationRepository notationRepository,
                         @Value("${gida-jari.avance.identite-pct:20}") int pctIdentite,
                         @Value("${gida-jari.avance.documents-pct:25}") int pctDocuments,
                         @Value("${gida-jari.avance.confirme-pct:30}") int pctConfirme,
                         @Value("${gida-jari.avance.confirme-chantiers:2}") int chantiersConfirme,
                         @Value("${gida-jari.avance.confirme-note:4.0}") double noteConfirme) {
        this.escrowTransactionRepository = escrowTransactionRepository;
        this.notationRepository = notationRepository;
        this.pctIdentite = pctIdentite;
        this.pctDocuments = pctDocuments;
        this.pctConfirme = pctConfirme;
        this.chantiersConfirme = chantiersConfirme;
        this.noteConfirme = noteConfirme;
    }

    /** Plafond d'avance du prestataire, en pourcentage du contrat (R-07). */
    public PlafondAvanceVue plafond(User prestataire) {
        if (!Fiches.identiteVerifiee(prestataire)) {
            return new PlafondAvanceVue(0, "Identité non vérifiée",
                    "Faites vérifier votre pièce d'identité pour pouvoir demander une avance de démarrage.");
        }
        long termines = escrowTransactionRepository.findByBeneficiaireIdOrderByCreatedAtDesc(prestataire.getId()).stream()
                .filter(t -> t.getStatut() == EscrowStatus.COMPLETED || t.getStatut() == EscrowStatus.RESOLVED_PROVIDER)
                .count();
        long avis = notationRepository.countByNotePourIdAndMasqueFalse(prestataire.getId());
        double note = prestataire.getProfileScore() == null ? 0 : prestataire.getProfileScore();
        if (termines >= chantiersConfirme && avis > 0 && note >= noteConfirme) {
            return new PlafondAvanceVue(pctConfirme, "Professionnel confirmé",
                    "Vous avez terminé " + termines + " chantiers avec une bonne note : avance jusqu'à " + pctConfirme + " %.");
        }
        if (prestataire.getKycLevel().ordinal() >= KycLevel.NIVEAU_5_DOCUMENTS_PROFESSIONNELS.ordinal()) {
            return new PlafondAvanceVue(pctDocuments, "Documents professionnels vérifiés",
                    "Vos documents professionnels sont vérifiés : avance jusqu'à " + pctDocuments + " %. Terminez "
                            + chantiersConfirme + " chantiers avec une bonne note pour passer à " + pctConfirme + " %.");
        }
        return new PlafondAvanceVue(pctIdentite, "Identité vérifiée",
                "Votre identité est vérifiée : avance jusqu'à " + pctIdentite
                        + " %. Faites vérifier vos documents professionnels pour passer à " + pctDocuments + " %.");
    }

    /**
     * Controle de l'avance demandee dans un devis (DV-04) : parts positives, total sous le
     * plafond. Message pret a afficher en cas de refus.
     */
    public int verifier(User prestataire, long materiaux, long mainOeuvre, long totalEtapes) {
        if (materiaux < 0 || mainOeuvre < 0) {
            throw new IllegalArgumentException("Les parts de l'avance ne peuvent pas être négatives");
        }
        PlafondAvanceVue p = plafond(prestataire);
        long avance = materiaux + mainOeuvre;
        if (avance == 0) {
            return p.plafondPct();
        }
        if (p.plafondPct() == 0) {
            throw new IllegalArgumentException(p.explication());
        }
        long max = maximum(totalEtapes, p.plafondPct());
        if (avance > max) {
            throw new IllegalArgumentException("Avance trop élevée : " + p.plafondPct() + " % du devis au plus, soit "
                    + DevisService.fcfa(max) + " FCFA.");
        }
        return p.plafondPct();
    }

    public static long maximum(long total, int pct) {
        return total * pct / 100;
    }

    /** R-10 : part d'avance remboursee sur chaque etape ; la derniere prend le reste. */
    public static List<Long> remboursements(List<Long> montants, long avance) {
        List<Long> r = new ArrayList<>();
        long total = montants.stream().mapToLong(Long::longValue).sum();
        if (avance <= 0 || total <= 0) {
            montants.forEach(m -> r.add(0L));
            return r;
        }
        long cumul = 0;
        for (int i = 0; i < montants.size(); i++) {
            long part = i == montants.size() - 1 ? avance - cumul : Math.floorDiv(avance * montants.get(i), total);
            r.add(part);
            cumul += part;
        }
        return r;
    }

    /** Vue de l'avance d'un devis : ce que le client depose a chaque etape (R-10). */
    public AvanceVue vue(Devis d) {
        long avance = d.avanceFcfa();
        List<DevisEtape> etapes = d.getEtapes();
        List<Long> parts = remboursements(etapes.stream().map(DevisEtape::getMontantFcfa).toList(), avance);
        List<AvanceEtape> lignes = new ArrayList<>();
        long reste = avance;
        for (int i = 0; i < etapes.size(); i++) {
            DevisEtape e = etapes.get(i);
            reste -= parts.get(i);
            lignes.add(new AvanceEtape(e.getOrdre(), e.getLibelle(), e.getMontantFcfa(), parts.get(i),
                    e.getMontantFcfa() - parts.get(i), reste));
        }
        long total = d.getMontantTotalFcfa() == null ? 0 : d.getMontantTotalFcfa();
        double pct = total > 0 ? Math.round(avance * 1000.0 / total) / 10.0 : 0;
        return new AvanceVue(avance, nz(d.getAvanceMateriauxFcfa()), nz(d.getAvanceMainOeuvreFcfa()),
                d.getPlafondAvancePct(), pct, lignes);
    }

    private static long nz(Long v) {
        return v == null ? 0 : v;
    }
}
