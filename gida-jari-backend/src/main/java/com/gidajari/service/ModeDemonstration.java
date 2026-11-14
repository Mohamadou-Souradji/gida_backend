package com.gidajari.service;

import com.gidajari.entity.User;
import com.gidajari.service.exception.AccesRefuseException;
import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Mode demonstration (D-04, RG-23) : tant que le paiement Mobile Money n'est pas branche,
 * l'argent se teste avec "Simuler le depot" et un bandeau "Demonstration : aucun argent reel"
 * sur tous les ecrans d'argent. En production : GJ_DEMO_MODE=false.
 */
@Component
@Getter
public class ModeDemonstration {

    public static final String BANDEAU = "Démonstration : aucun argent réel n'est déposé ni versé.";

    private final boolean actif;
    private final boolean tousLesComptes;
    private final boolean paiementActif;

    public ModeDemonstration(@Value("${gida-jari.demo.actif:true}") boolean actif,
                             @Value("${gida-jari.demo.tous-les-comptes:true}") boolean tousLesComptes,
                             @Value("${gida-jari.mobile-money.mode:simulation}") String modeMobileMoney) {
        this.actif = actif;
        this.tousLesComptes = tousLesComptes;
        this.paiementActif = "operateur".equalsIgnoreCase(modeMobileMoney.trim());
    }

    /** Ce compte peut-il utiliser "Simuler le depot" ? */
    public boolean simulationAutorisee(User u) {
        return actif && u != null && (tousLesComptes || u.isCompteTest());
    }

    public void exigerSimulationAutorisee(User u) {
        if (!actif) {
            throw new IllegalStateException("Le mode démonstration n'est pas actif : le dépôt se fait par Mobile Money.");
        }
        if (!simulationAutorisee(u)) {
            throw new AccesRefuseException("« Simuler le dépôt » est réservé aux comptes de test.");
        }
    }
}
