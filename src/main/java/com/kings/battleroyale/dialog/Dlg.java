package com.kings.battleroyale.dialog;

import com.kings.battleroyale.KingsBattleRoyale;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Thin wrapper over Paper's NATIVE Dialog API (io.papermc.paper.dialog, Paper 1.21.7+).
 * Every Paper-dialog call in the plugin is in this file. Click callbacks are server-side, single-use, expire, are
 * rate-limited, run on the main thread and ALWAYS re-validate through PlayerActions (never trusting the dialog state).
 */
public final class Dlg {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private final KingsBattleRoyale plugin;

    public Dlg(KingsBattleRoyale plugin) { this.plugin = plugin; }

    public Menu menu(String titleMiniMessage) { return new Menu(MM.deserialize(titleMiniMessage)); }

    private ActionButton button(String label, String tooltip, int width, Consumer<Player> onClick) {
        DialogAction action = DialogAction.customClick((view, audience) -> {
            if (!(audience instanceof Player p)) return;
            Runnable job = () -> {
                if (!p.isOnline()) return;
                if (!plugin.security().allow(p.getUniqueId(), "dialog", plugin.settings().dialogCooldownMs)) return;
                try { onClick.accept(p); }
                catch (Throwable t) { plugin.logs().error("Dialog action failed for " + p.getName(), t); plugin.msg().send(p, "dialog-error"); }
            };
            if (Bukkit.isPrimaryThread()) job.run(); else Bukkit.getScheduler().runTask(plugin, job);
        }, ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(10)).build());
        return ActionButton.create(MM.deserialize(label), tooltip == null ? null : MM.deserialize(tooltip), width, action);
    }

    private ActionButton closeButton(String label) { return ActionButton.create(MM.deserialize(label), null, 150, null); }

    public final class Menu {
        private final Component title;
        private final List<DialogBody> body = new ArrayList<>();
        private final List<ActionButton> buttons = new ArrayList<>();
        private int columns = 2;
        private String closeLabel = "<gray>Close";

        private Menu(Component title) { this.title = title; }

        public Menu text(String mm) { body.add(DialogBody.plainMessage(MM.deserialize(mm))); return this; }
        public Menu button(String label, String tooltip, Consumer<Player> onClick) { buttons.add(Dlg.this.button(label, tooltip, 150, onClick)); return this; }
        public Menu button(String label, Consumer<Player> onClick) { return button(label, null, onClick); }
        public Menu columns(int c) { columns = Math.max(1, c); return this; }
        public Menu closeLabel(String l) { closeLabel = l; return this; }

        public void show(Player p) {
            if (buttons.isEmpty()) buttons.add(closeButton(closeLabel));
            Dialog d = Dialog.create(f -> f.empty()
                    .base(DialogBase.builder(title).canCloseWithEscape(true).body(body).build())
                    .type(DialogType.multiAction(buttons, closeButton(closeLabel), columns)));
            p.showDialog(d);
        }
    }

    /** Native confirmation dialog (Yes / No). */
    public void confirm(Player p, String titleMm, List<String> bodyMm, Consumer<Player> yes, Consumer<Player> no) {
        List<DialogBody> body = new ArrayList<>();
        for (String s : bodyMm) body.add(DialogBody.plainMessage(MM.deserialize(s)));
        Dialog d = Dialog.create(f -> f.empty()
                .base(DialogBase.builder(MM.deserialize(titleMm)).canCloseWithEscape(true).body(body).build())
                .type(DialogType.confirmation(button("<green><bold>Confirm", null, 140, yes), button("<red>Cancel", null, 140, no))));
        p.showDialog(d);
    }
}
