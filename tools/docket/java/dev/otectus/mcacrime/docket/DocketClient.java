package dev.otectus.mcacrime.docket;

import dev.otectus.mcacrime.client.ClientCaseRegistryData;
import dev.otectus.mcacrime.client.screen.CaseRegistryScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

/** Watches one case in the real Docket screen and records the number it draws, tick by tick. */
public final class DocketClient {
    private final Minecraft mc = Minecraft.getInstance();
    private final Path out = Path.of(System.getProperty("crime.gameplay.output"));
    private final String server = System.getProperty("crime.gameplay.server", "");
    private final boolean second = "docket-resume".equals(System.getProperty("crime.gameplay.role"));
    private String step = "connect";
    private int ticks, since, shots;
    private boolean connected, done;

    static void start() {
        MinecraftForge.EVENT_BUS.register(new DocketClient());
    }

    @SubscribeEvent
    public void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (done) return;
        ticks++;
        since++;
        try {
            if (!connected && mc.screen != null && (mc.screen instanceof TitleScreen
                    || mc.screen.getClass().getSimpleName().contains("Accessibility"))) {
                mc.options.pauseOnLostFocus = false;
                connected = true;
                ConnectScreen.startConnecting(new TitleScreen(), mc, ServerAddress.parseString(server),
                        new ServerData("Docket QA", server, false), false);
            }
            if (mc.player == null || mc.level == null) return;
            if (mc.screen instanceof CaseRegistryScreen) sample();
            if (second) resumed(); else first();
        } catch (Throwable failure) {
            finish("FAIL.txt", step + ": " + failure);
            failure.printStackTrace();
        }
    }

    private void first() throws Exception {
        switch (step) {
            case "connect" -> { if (since > 60) { command("tp @s 1000 ~ 1000"); to("travel"); } }
            case "travel" -> { if (since > 60) { command("docketqa setup"); to("settle"); } }
            case "settle" -> { if (since > 40) { mc.setScreen(new CaseRegistryScreen(null)); to("open"); } }
            case "open" -> { if (since > 20) { choose("first"); to("watch"); } }
            case "watch" -> {
                if (since == 20 || since == 300) shot("open");
                if (since > 310) { mc.setScreen(null); to("closed"); }
            }
            case "closed" -> { if (since > 200) { mc.setScreen(new CaseRegistryScreen(null)); to("reopened"); } }
            case "reopened" -> {
                if (since == 40) shot("reopened");
                if (since > 60) { choose("away"); to("away"); }
            }
            case "away" -> {
                if (since == 110) shot("away");
                if (since > 120) { choose("first"); mc.setScreen(null); to("leave"); }
            }
            case "leave" -> {
                if (since == 5) {
                    connected = false;
                    mc.level.disconnect();
                    mc.clearLevel();
                    mc.setScreen(new TitleScreen());
                    to("again");
                }
            }
            case "again" -> {
                if (since > 60) {
                    note("cache after reconnect: detail=" + (ClientCaseRegistryData.detail() != null)
                            + " page=" + (ClientCaseRegistryData.page() != null));
                    mc.setScreen(new CaseRegistryScreen(null));
                    to("reselect");
                }
            }
            case "reselect" -> { if (since > 20) { choose("first"); to("reconnected"); } }
            case "reconnected" -> {
                if (since == 40) shot("reconnected");
                if (since > 120) finish("PASS.txt", "PASS first client session\n");
            }
            default -> throw new IllegalStateException(step);
        }
    }

    private void resumed() throws Exception {
        switch (step) {
            case "connect" -> { if (since > 60) { mc.setScreen(new CaseRegistryScreen(null)); to("open"); } }
            case "open" -> { if (since > 20) { choose("first"); to("restarted"); } }
            case "restarted" -> {
                if (since == 40) shot("restarted");
                if (since > 60) { command("docketqa second"); to("wait"); }
            }
            case "wait" -> { if (since > 10) { choose("second"); to("to-the-end"); } }
            case "to-the-end" -> {
                if (since == 30 || since == 1200 || since == 2250) shot("second");
                if (since > 2500) { shot("second"); to("end"); }
            }
            case "end" -> { if (since > 10) finish("PASS.txt", "PASS resumed client session\n"); }
            default -> throw new IllegalStateException(step);
        }
    }

    private void to(String next) {
        step = next;
        since = 0;
    }

    private void command(String text) {
        mc.player.connection.sendCommand(text);
    }

    /** Clicks the case's row where the list draws it, or asks for it the way a click does when it is on another page. */
    private void choose(String name) throws Exception {
        UUID id = DocketChecks.id(name + "-case");
        var page = ClientCaseRegistryData.page();
        CaseRegistryScreen screen = (CaseRegistryScreen) mc.screen;
        for (int i = 0; page != null && i < page.rows().size(); i++) {
            if (page.rows().get(i).caseId().equals(id)) {
                // Through the vanilla type: the reobfuscator only renames calls it can trace to a vanilla owner.
                ((net.minecraft.client.gui.screens.Screen) screen).mouseClicked(number(screen, "listLeft") + 6, number(screen, "listTop") + i * number(screen, "ROW_H") + 4, 0);
                note("chose " + name + " from the list: " + id.equals(ClientCaseRegistryData.selectedCaseId()));
                if (id.equals(ClientCaseRegistryData.selectedCaseId())) return;
            }
        }
        ClientCaseRegistryData.selectCase(id);
        var pending = CaseRegistryScreen.class.getDeclaredField("pendingDetailCaseId");
        pending.setAccessible(true);
        pending.set(screen, id);
        note("chose " + name + " directly");
    }

    private static int number(Object from, String field) throws Exception {
        var f = CaseRegistryScreen.class.getDeclaredField(field);
        f.setAccessible(true);
        return f.getInt(from);
    }

    private void sample() throws Exception {
        var packet = ClientCaseRegistryData.detail();
        var detail = packet == null ? null : packet.detail();
        if (detail == null) return;
        long shown = detail.remainingJailTicks();
        String pause = "";
        try {
            // 1.0.3 draws the number it was sent; 1.0.4 draws this one and has a reason to go with it.
            shown = (long) ClientCaseRegistryData.class.getMethod("sentenceTicksLeft").invoke(null);
            pause = (String) detail.getClass().getMethod("pauseKey").invoke(detail);
        } catch (NoSuchMethodException older) {
            // nothing to add
        }
        var seq = ClientCaseRegistryData.class.getDeclaredField("detailSeq");
        seq.setAccessible(true);
        String name = "?";
        for (String each : DocketChecks.SUSPECTS) if (DocketChecks.id(each + "-case").equals(detail.caseId())) name = each;
        Files.writeString(out.resolve("docket-client.csv"), mc.level.getGameTime() + "," + step + "," + name + "," + shown
                + "," + detail.custodyStatusKey() + "," + detail.resolution() + "," + pause + "," + seq.getInt(null) + "\n",
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private void shot(String name) {
        Screenshot.grab(out.toFile(), String.format("%02d-%s.png", ++shots, name), mc.getMainRenderTarget(), m -> {});
    }

    private void note(String text) throws IOException {
        Files.writeString(out.resolve("notes.txt"), step + ": " + text + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private void finish(String file, String text) {
        done = true;
        try {
            Files.writeString(out.resolve(file), text);
        } catch (IOException failure) {
            failure.printStackTrace();
        }
        mc.stop();
    }
}
