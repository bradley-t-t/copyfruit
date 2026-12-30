package services.setups;

import models.platforms.Platform;
import services.pairings.PairingGuestService.PairingException;
import services.pairings.PairingGuestService.Problem;
import services.status.StatusService.State;

import java.util.Optional;
import java.util.function.Consumer;

/// Puts the setup window in one situation, with no network, pairing or permission behind it.
public final class SampleSetupService extends SetupService {
    public static final String CODE = "602948291375";
    public static final String NEWER = "NEWER";
    /// Set aside for documentation, so it is nobody's.
    private static final String ADDRESS = "192.0.2.2";
    private final Situation situation;

    /// The problem is what connecting runs into, or null.
    public record Situation(String name, Platform platform, boolean isPaired, boolean isHub, boolean isClosed, State state, boolean areFilesRefused, boolean isOutdated, Problem problem) {
    }

    public SampleSetupService(Situation situation) {
        super(null, null, null, situation.platform());
        this.situation = situation;
    }

    @Override
    public boolean isPaired() {
        return situation.isPaired();
    }

    @Override
    public boolean isHub() {
        return situation.isHub();
    }

    @Override
    public boolean isClosed() {
        return situation.isClosed();
    }

    @Override
    public State state() {
        return situation.state();
    }

    @Override
    public boolean areFilesRefused() {
        return situation.areFilesRefused();
    }

    @Override
    public String address() {
        return ADDRESS;
    }

    @Override
    public Optional<String> newer() {
        return situation.isOutdated() ? Optional.of(NEWER) : Optional.empty();
    }

    @Override
    public void offerPairing(Consumer<String> onCode, Consumer<String> onPaired) {
        onCode.accept(CODE);
    }

    @Override
    public void stopPairing() {
    }

    @Override
    public void join(String code, String address) throws PairingException {
        throw new PairingException(situation.problem(), null);
    }
}
