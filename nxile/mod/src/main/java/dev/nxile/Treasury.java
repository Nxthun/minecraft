package dev.nxile;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * The server treasury (locked decision 7): every coin spent goes in, every coin paid out comes from it.
 * Balance is in spurs (Numismatics' smallest coin). Fixed supply: it starts at START and only moves.
 */
public final class Treasury extends SavedData {
    public static final long START = 2_000_000L;
    private long balance = START;
    private long paidOut;
    private long takenIn;

    public static Treasury get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(Treasury::new, Treasury::load, null), "nxile_treasury");
    }

    private static Treasury load(CompoundTag tag, HolderLookup.Provider provider) {
        Treasury t = new Treasury();
        t.balance = tag.getLong("balance");
        t.paidOut = tag.getLong("paid_out");
        t.takenIn = tag.getLong("taken_in");
        return t;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        tag.putLong("balance", balance);
        tag.putLong("paid_out", paidOut);
        tag.putLong("taken_in", takenIn);
        return tag;
    }

    public long balance() { return balance; }
    public long paidOut() { return paidOut; }
    public long takenIn() { return takenIn; }

    /** Payout multiplier: full while the treasury holds half its start or more, down to 25% when nearly empty. */
    public double payoutFactor() {
        return factorAt(balance);
    }

    /** The payout factor the treasury would have holding {@code bal}. */
    public static double factorAt(long bal) {
        return Math.max(0.25, Math.min(1.0, bal / (START * 0.5)));
    }

    /** Takes up to {@code amount}; returns what was actually taken. */
    public long withdraw(long amount) {
        long got = Math.max(0, Math.min(amount, balance));
        balance -= got;
        paidOut += got;
        setDirty();
        return got;
    }

    public void deposit(long amount) {
        if (amount <= 0) return;
        balance += amount;
        takenIn += amount;
        setDirty();
    }
}
