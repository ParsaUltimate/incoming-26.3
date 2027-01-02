package ua.zentix.incoming;

import java.util.UUID;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import ua.zentix.incoming.nuclear.radiation.RadiationDose;
import ua.zentix.incoming.util.WorldClock;

/** Exercise saved pending terrain and exposure independently of the client-facing cloud. */
final class ExposureProbe {
    private static final BlockPos CENTER = new BlockPos(8,212,8);
    static void seed(ServerLevel w) {
        var server = w.getServer();
        server.getGameRules().set(WorldRules.NUCLEAR,true,server);
        for (var p : BlockPos.betweenClosed(CENTER.offset(-6,-12,-6), CENTER.offset(6,-1,6)))
            w.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        w.setBlockAndUpdate(CENTER.below(3).east(3), Blocks.BEDROCK.defaultBlockState());
        NuclearHistory.get(w).record(w,CENTER,1,false);
        System.out.println("INCOMING_HISTORY_SAVED time=" + WorldClock.ticks(w));
    }

    static void verify(ServerLevel w) {
        var history = NuclearHistory.get(w);
        if (history.events.size() != 1 || WorldClock.ticks(w) <= 0) throw new AssertionError("Missing world history");
        var e = history.events.getFirst();
        if (e.kt != 1 || !CENTER.equals(e.at) || e.queue.isEmpty() || e.air) throw new AssertionError("Lost event data");
        if (!w.getBlockState(CENTER.below()).isAir() || !w.getBlockState(CENTER.below(3).east(3)).is(Blocks.BEDROCK))
            throw new AssertionError("Resumed work or bedrock");
        var glass = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getValue(Incoming.id("trinitite"));
        if (!w.getBlockState(CENTER.below(e.depth)).is(glass)) throw new AssertionError("Wrong crater depth " + e.depth);
        // Exercise two consecutive model steps in the rain interval without waiting 20 real minutes.
        e.update(e.born + 24000, e.anchor);
        e.update(e.born + 24020, e.anchor + 20);
        var p = FakePlayer.get(w,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"CounterTest"));
        p.snapTo(CENTER.getX()+0.5, CENTER.getY()+2, CENTER.getZ()+0.5);
        var a = (AttachmentTarget) p;
        Fallout.tick(p,history);
        var open = a.getAttachedOrElse(Fallout.DOSE, RadiationDose.NONE);
        if (open.rate() <= 0 || open.doseGy() <= 0 || open.contamination() <= 0)
            throw new AssertionError("Missing fallout " + open);
        a.removeAttached(Fallout.DOSE);
        for (int i = 6; i < 10; i++) w.setBlockAndUpdate(CENTER.above(i),Blocks.STONE.defaultBlockState());
        Fallout.tick(p,history);
        var roof = a.getAttachedOrElse(Fallout.DOSE, RadiationDose.NONE);
        // A narrow roof stops rain immediately. Ground shine still arrives from the sides.
        if (roof.contamination() != 0 || roof.doseGy() <= 0 || roof.doseGy() >= open.doseGy())
            throw new AssertionError("Rain or lateral exposure " + roof + " open=" + open);
        a.removeAttached(Fallout.DOSE);
        for (var pos : BlockPos.betweenClosed(CENTER.offset(-2,0,-2), CENTER.offset(2,6,2))) {
            if (pos.getX() == CENTER.getX() && pos.getZ() == CENTER.getZ()
                    && pos.getY() >= CENTER.getY()+2 && pos.getY() <= CENTER.getY()+4) continue;
            w.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
        }
        Fallout.tick(p,history);
        var covered = a.getAttachedOrElse(Fallout.DOSE, RadiationDose.NONE);
        if (covered.contamination() > 0 || covered.doseGy() >= Math.min(roof.doseGy(), open.doseGy() / 10))
            throw new AssertionError("Shielding " + covered);
        var washed = Fallout.step(open,1,0,0,1,0.01,1,false,true,false);
        if (washed.contamination() >= open.contamination() || washed.doseGy() < open.doseGy())
            throw new AssertionError("Water should remove dust, not accumulated dose");
        System.out.println("INCOMING_HISTORY_RESTORED depth=" + e.depth + " queued=" + e.queue.size()
                + " exposed=" + open.doseGy() + " roof=" + roof.doseGy() + " shielded=" + covered.doseGy() + " washed=true");
    }
}
