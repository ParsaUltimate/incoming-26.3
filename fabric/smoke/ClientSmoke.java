package ua.zentix.incoming.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import java.nio.file.Path;
import java.nio.file.Files;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import ua.zentix.incoming.Content;
import ua.zentix.incoming.SetLoadout;
import ua.zentix.incoming.strike.WeaponType;
import net.minecraft.world.InteractionHand;
import ua.zentix.incoming.strike.Loadout;

/** Allow the resource reload and several rendered frames before probing the editor. */
public final class ClientSmoke implements ClientModInitializer {
    private final boolean pair = Files.exists(Path.of("pair-only"));
    private int pairTicks;
    private int ticks;
    private boolean sent;
    private int scopeTicks;
    private boolean tracked;
    private int cloudTicks;
    private int mapTicks, cameraTicks;
    private boolean testingMap, sawLancet;
    private boolean fired;
    private int titleTicks;
    private int editorTicks;

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (++ticks % 200 == 0) {
                System.out.println("Smoke screen " + client.gui.screen() + " overlay " + client.gui.overlay());
            }
            if (client.gui.screen() instanceof net.minecraft.client.gui.screens.DisconnectedScreen failed) {
                throw new AssertionError("Loopback disconnected: " + failed.getNarrationMessage().getString());
            }
            if (ticks > (pair ? 3600 : 1600)) throw new AssertionError("Timed out waiting for title, editor or settings sync");
            if (client.gui.overlay() != null) return;
            if (client.gui.screen() instanceof TitleScreen && ++titleTicks == 20) {
                if (client.getSoundManager().getSoundEvent(ua.zentix.incoming.Incoming.id("designator.lock")) == null) {
                    throw new AssertionError("No designator lock event after reload");
                }
                System.out.println("INCOMING_SMOKE_TITLE");
                client.gui.setScreen(new DesignatorScreen(InteractionHand.MAIN_HAND, Loadout.DEFAULT));
            } else if (client.gui.screen() instanceof DesignatorScreen && ++editorTicks == 20) {
                System.out.println("INCOMING_SMOKE_EDITOR");
                if (!Files.exists(Path.of("test-port"))) {
                    client.stop();
                    return;
                }
                String host;
                try {
                    host = "127.0.0.1:" + Integer.parseInt(Files.readString(Path.of("test-port")).trim());
                } catch (java.io.IOException ex) {
                    throw new IllegalStateException(ex);
                }
                ConnectScreen.startConnecting(new TitleScreen(), client, ServerAddress.parseString(host),
                        new ServerData("Incoming smoke", host, ServerData.Type.OTHER), false, null);
            } else if (client.player != null && client.player.getMainHandItem().getItem() == Content.DESIGNATOR
                    && IncomingClient.limits().maxSalvo() == 7 && ClientPlayNetworking.canSend(SetLoadout.TYPE)) {
                if (pair) {
                    int stage = IncomingClient.limits().maxSpread();
                    if (ticks % 100 == 0) System.out.println("INCOMING_PAIR_STAGE " + stage);
                    if (stage != 120 && stage != 121) return;
                    var choice = client.player.getMainHandItem().getOrDefault(Content.LOADOUT, Loadout.DEFAULT);
                    if (choice == null) return;
                    boolean lead = choice.weapon() == WeaponType.NUKE;
                    int time = ++pairTicks;
                    if (stage == 120 && lead && (time == 30 || time == 110)) {
                        ClientPlayNetworking.send(new ua.zentix.incoming.MapShot(WeaponType.NUKE,
                                new net.minecraft.core.BlockPos(8,0,24)));
                        System.out.println("INCOMING_PAIR_REVIEW " + time);
                    }
                    if (stage == 120 && !lead && time % 20 == 0) {
                        System.out.println("INCOMING_PAIR_CONFIRM " + time);
                        ClientPlayNetworking.send(new ua.zentix.incoming.SecondKey());
                    }
                    if (stage == 121) {
                        for (var e : client.level.entitiesForRendering()) {
                            if (e.getType() == Content.BALLISTIC && !e.isInvisible()) {
                                System.out.println("INCOMING_PAIR_TRACKED role=" + (lead ? "lead" : "partner"));
                                client.stop();
                                return;
                            }
                        }
                    }
                    return;
                }
                if (testingMap) {
                    var setting = client.player.getMainHandItem().get(Content.LOADOUT);
                    if (setting == null || setting.weapon() != WeaponType.LOITER) return;
                    if (++mapTicks == 1) client.gui.setScreen(new TargetMap());
                    if (mapTicks == 15 && client.gui.screen() instanceof TargetMap map) {
                        int cell = Math.max(1, Math.min(map.height - 74, map.width - 18) / 81);
                        int left = (map.width - cell * 81) / 2;
                        int top = (map.height - cell * 81 - 20) / 2;
                        map.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(left + 40 * cell, top + 52 * cell,
                                new net.minecraft.client.input.MouseButtonInfo(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT, 0)), false);
                        map.keyPressed(new net.minecraft.client.input.KeyEvent(
                                com.mojang.blaze3d.platform.InputConstants.KEY_RETURN, 0, 0));
                        if (client.gui.screen() instanceof TargetMap) throw new AssertionError("Map declined selection");
                    }
                    if (IncomingClient.limits().maxSpread() == 2) {
                        if (cameraTicks == 0) {
                            boolean ready = false;
                            for (var entity : client.level.entitiesForRendering()) {
                                if (entity instanceof ua.zentix.incoming.Strike shot && shot.getType() == Content.LOITER
                                        && shot.airborne() && shot.operatorId() == client.player.getId()) ready = true;
                            }
                            if (!ready) return;
                            System.out.println("INCOMING_SMOKE_MAP");
                        }
                        // The earlier pad-launched Shahed can still be flying its full route.
                        // N visits it (video or remote map), the Lancet, then the operator.
                        if (++cameraTicks > 1 && cameraTicks % 5 != 1) return;
                        if (cameraTicks > 1) {
                            if (sawLancet) {
                                if (FlightMonitor.active() || client.getCameraEntity() != client.player)
                                    throw new AssertionError("Camera did not return");
                                System.out.println("INCOMING_SMOKE_CAMERA");
                                client.stop();
                                return;
                            }
                            if (client.getCameraEntity().getType() == Content.LOITER) {
                                sawLancet = true;
                            } else if (cameraTicks != 6 || !FlightMonitor.active()
                                    || !(FlightMonitor.mapped() || client.getCameraEntity().getType() == Content.DRONE)) {
                                throw new AssertionError("Camera did not follow Lancet");
                            } else {
                                System.out.println("INCOMING_SMOKE_PRIOR_FLIGHT map=" + FlightMonitor.mapped());
                            }
                        }
                        var key = net.minecraft.client.KeyMapping.get(ua.zentix.incoming.Incoming.CAMERA_KEY);
                        net.minecraft.client.KeyMapping.click(key.getDefaultKey());
                    }
                    return;
                }
                if (!sent) {
                    sent = true;
                    ClientPlayNetworking.send(new SetLoadout(InteractionHand.MAIN_HAND,
                            Loadout.DEFAULT.withWeapon(WeaponType.ROCKET).withCount(99).withSpread(0)));
                } else {
                    var result = client.player.getMainHandItem().get(Content.LOADOUT);
                    if (result != null && result.weapon() == WeaponType.ROCKET && result.count() == 7) {
                        if (client.gui.screen() != null || client.level == null) return;
                        var player = client.player;
                        if (++scopeTicks == 1) System.out.println("INCOMING_SMOKE_SERVER_CLAMP");
                        player.setYRot(0);
                        player.setXRot(0);
                        client.options.keyUse.setDown(true);
                        if (scopeTicks % 100 == 0) System.out.println("Scope " + Scope.active(player)
                                + " at " + player.position() + " spread " + IncomingClient.limits().maxSpread());
                        if (scopeTicks == 20 || (!fired && IncomingClient.limits().maxSpread() == 0
                                && Scope.active(player) && !player.getCooldowns().isOnCooldown(player.getMainHandItem()))) {
                            if (!Scope.active(player)) throw new AssertionError("Scope did not activate");
                            fired = IncomingClient.limits().maxSpread() == 0;
                            net.minecraft.client.KeyMapping.click(client.options.keyAttack.getDefaultKey());
                            System.out.println("INCOMING_SMOKE_CLICK " + fired);
                        }
                        for (var e : client.level.entitiesForRendering()) {
                            if (e.getType() == Content.BURST) {
                                if (!e.shouldRenderAtSqrDistance(128 * 128)) throw new AssertionError("Distant plume culled");
                                cloudTicks++;
                            }
                            if (e.getType() == Content.ROCKET && !e.isInvisible()) tracked = true;
                        }
                        if (IncomingClient.limits().maxSpread() == 1 && cloudTicks >= 40) {
                            if (!PlumeVolume.enabled() || !PlumeVolume.submitted) throw new AssertionError("No volume submission");
                            System.out.println("INCOMING_SMOKE_VOLUME");
                            System.out.println("INCOMING_SMOKE_CLOUD ticks=" + cloudTicks);
                            if (!tracked || !fired) throw new AssertionError("No client flight");
                            System.out.println("INCOMING_SMOKE_FLIGHT");
                            client.options.keyUse.setDown(false);
                            testingMap = true;
                            ClientPlayNetworking.send(new SetLoadout(InteractionHand.MAIN_HAND, Loadout.DEFAULT.withWeapon(WeaponType.LOITER)));
                        }
                    }
                }
            }
        });
    }
}
