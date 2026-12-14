package io.github.zakuro.android;

import java.io.IOException;

/**
 * Host-side checks of which game a setup may take (EmblemGames.checkSetup): a title 3comp doesn't know gets an entry
 * made from its file, and setting a game up again refuses another game's file, naming both. Run with the platform android.jar on the
 * classpath.
 */
public final class SetupIdentityCheck {
    static int checks;

    static void require(boolean ok, String what) { checks++; if (!ok) throw new AssertionError(what); }

    /** The entry of a file that is the game found, taken by a setup for expected. */
    static EmblemGames.Entry taken(String found, String expected) throws IOException {
        EmblemGames.Entry e = EmblemGames.identified(found, "", "");
        EmblemGames.checkSetup(e, expected);
        return e;
    }

    static String refusal(String found, String expected) {
        try { taken(found, expected); } catch (IOException e) { return e.getMessage(); }
        throw new AssertionError("a setup of " + expected + " took " + found);
    }

    public static void main(String[] args) throws Exception {
        require(taken(EmblemGames.FATES.id, null) == EmblemGames.FATES, "a first setup takes Fates");
        require(taken(EmblemGames.ECHOES.id, null) == EmblemGames.ECHOES, "a first setup takes whichever game the file is");
        require(taken(EmblemGames.AWAKENING.id, EmblemGames.AWAKENING.id) == EmblemGames.AWAKENING, "set up again with the same game");

        EmblemGames.Entry unknown = EmblemGames.identified("0004000000033600", "CTR-P-AQEP", "Ocarina of Time 3D");
        EmblemGames.checkSetup(unknown, null);
        require(!unknown.known() && unknown.name.equals("Ocarina of Time 3D") && unknown.region().equals("EUR"), "a game 3comp doesn't know");
        require(EmblemGames.identified("0004000000033600", "", "").name.equals("0004000000033600"), "a file with no name shows its title ID");
        require(EmblemGames.FATES.known() && EmblemGames.KIRBY_ROBOBOT.region().equals("USA"), "a known game with a cart for all regions");
        String otherUnknown = refusal("0004000000033600", EmblemGames.FATES.id);
        require(otherUnknown.contains("0004000000033600") && otherUnknown.contains(EmblemGames.FATES.name), "it can't replace another: " + otherUnknown);

        String other = refusal(EmblemGames.ECHOES.id, EmblemGames.AWAKENING.id);
        require(other.contains(EmblemGames.ECHOES.name) && other.contains(EmblemGames.AWAKENING.name), "both games are named: " + other);

        // Awakening's European release has its own entry (cart), with Awakening's mods
        String eur = EmblemGames.AWAKENING_EUR.id;
        require(eur.equals("000400000009F100") && EmblemGames.AWAKENING_EUR.code.equals("CTR-P-AFEP"), "the EUR entry");
        require(taken(eur, null) == EmblemGames.AWAKENING_EUR, "a first setup takes Awakening EUR");
        require(taken(eur, eur) == EmblemGames.AWAKENING_EUR, "set up again with the same release");
        require(EmblemGames.isAwakening(eur) && EmblemGames.isAwakening(EmblemGames.AWAKENING.id) && !EmblemGames.isAwakening(EmblemGames.ECHOES.id)
                && !EmblemGames.isAwakening(null), "both releases have Awakening's mods");
        require(EmblemGames.AWAKENING_EUR.region().equals("EUR") && EmblemGames.AWAKENING.region().equals("USA"), "regions");
        String region = refusal(eur, EmblemGames.AWAKENING.id);
        require(region.contains("EUR release") && region.contains("USA release") && region.contains(eur), "a release switch names both: " + region);
        EmblemGames.Entry ruby = taken("000400000011C400", null);
        EmblemGames.Entry sapphire = taken("000400000011C500", null);
        require(ruby == EmblemGames.OMEGA_RUBY && ruby.code.equals("CTR-P-ECRA"), "a first setup takes Omega Ruby");
        require(sapphire == EmblemGames.ALPHA_SAPPHIRE && sapphire.code.equals("CTR-P-ECLA"), "a first setup takes Alpha Sapphire");
        for (EmblemGames.Entry oras : new EmblemGames.Entry[]{ruby, sapphire}) {
            require(taken(oras.id, oras.id) == oras && oras.region().equals("USA"), "set up the same US release again");
            require(oras.oras && !EmblemGames.hasHdMovies(oras.id) && !EmblemGames.isAwakening(oras.id), "ORAS features");
        }
        require(EmblemGames.shortName(ruby).equals("Omega Ruby") && EmblemGames.shortName(sapphire).equals("Alpha Sapphire"), "ORAS short names");
        String otherVersion = refusal(ruby.id, sapphire.id);
        require(otherVersion.contains(ruby.name) && otherVersion.contains(sapphire.name), "an ORAS version switch names both");
        System.out.println("SetupIdentity: " + checks + " checks passed");
    }
}
