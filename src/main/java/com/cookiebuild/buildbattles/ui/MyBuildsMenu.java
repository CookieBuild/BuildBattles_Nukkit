package com.cookiebuild.buildbattles.ui;

import static com.cookiebuild.buildbattles.BuildBattles.message;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.geysermc.cumulus.form.SimpleForm;

import com.cookiebuild.buildbattles.BuildBattles;
import com.cookiebuild.buildbattles.gallery.BuildGalleryService;
import com.cookiebuild.buildbattles.gallery.GalleryCapturePolicy;
import com.cookiebuild.buildbattles.gallery.PostgresBuildGalleryRepository.OwnerPage;
import com.cookiebuild.cookiedough.player.PlayerManager;
import com.cookiebuild.cookiedough.player.PlayerState;
import com.cookiebuild.cookiedough.ui.BedrockButtonText;
import com.cookiebuild.cookiedough.ui.BedrockFormSupport;
import com.cookiebuild.cookiedough.ui.BedrockMenuSessionRegistry;
import com.cookiebuild.cookiedough.ui.MainThreadPlayerAction;
import com.cookiebuild.cookiedough.ui.MenuLore;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;

/** Owner-initiated page only. Reading a creation never changes its publication status. */
public final class MyBuildsMenu implements Listener {
    private static final String PAGE = "buildbattles:my_builds";
    private final BedrockMenuSessionRegistry requests = new BedrockMenuSessionRegistry();
    private final BuildBattles plugin;
    private final BuildGalleryService gallery;
    private final BiConsumer<Player, Boolean> save;

    public MyBuildsMenu(BuildBattles plugin, BuildGalleryService gallery, BiConsumer<Player, Boolean> save) {
        this.plugin = plugin;
        this.gallery = gallery;
        this.save = save;
    }

    enum Action { VIEW, PUBLIC, PRIVATE, CLOSE }

    record Button(int slot, Action action, String label, String detail, String url) { }

    record Page(String title, String status, String empty, String notice, List<Button> buttons) {
        Button atSlot(int slot) {
            return buttons.stream().filter(button -> button.slot() == slot).findFirst().orElse(null);
        }
    }

    static Page model(Player player, OwnerPage page, String host, boolean unconfirmed) {
        String status = message(player, unconfirmed ? "bb.gallery.unconfirmed"
                : page.privateByDefault() ? "bb.gallery.status.off" : "bb.gallery.status.on");
        String notice = message(player, "bb.gallery.consent");
        List<Button> buttons = new ArrayList<>();
        for (var build : page.builds()) {
            String url = build.code() == null || unconfirmed ? null
                    : GalleryCapturePolicy.shareUrl(host, build.code());
            String visibility = message(player, build.code() == null ? "bb.gallery.private"
                    : unconfirmed ? "bb.gallery.unconfirmed" : "bb.gallery.public");
            buttons.add(new Button(10 + buttons.size(), Action.VIEW, BuildBattles.themeName(player, build.themeName()),
                    message(player, "bb.gallery.detail", build.blocks(), visibility), url));
        }
        buttons.add(new Button(20, Action.PRIVATE, message(player, "bb.gallery.choose_private"), notice, null));
        buttons.add(new Button(22, Action.PUBLIC, message(player, "bb.gallery.publish_new"), notice, null));
        buttons.add(new Button(24, Action.CLOSE, message(player, "bb.form.close"), "", null));
        return new Page(message(player, "bb.gallery.mine"), status,
                page.builds().isEmpty() ? message(player, "bb.gallery.empty") : "", notice, List.copyOf(buttons));
    }

    private static boolean inLobby(Player player) {
        var current = PlayerManager.getPlayer(player);
        return current != null && current.getState() == PlayerState.LOBBY;
    }

    public void open(Player player) {
        UUID id = player.getUniqueId();
        UUID request = requests.issue(id, PAGE);
        long version = gallery.revision(id);
        boolean interactive = inLobby(player);
        gallery.recent(id, page -> {
            if (!requests.consume(id, request, PAGE) || !player.isOnline() || version != gallery.revision(id)) return;
            if (page == null) {
                player.sendMessage(message(player, "bb.gallery.unavailable"));
                return;
            }
            Page model = model(player, page, gallery.host(), gallery.hidden(id));
            if (!interactive) {
                // A manual /bb galerie list during gameplay stays a read-only chat listing.
                player.sendMessage(model.status());
                if (!model.empty().isEmpty()) player.sendMessage(model.empty());
                model.buttons().stream().filter(b -> b.action() == Action.VIEW).forEach(b -> show(player, b));
                return;
            }
            if (!inLobby(player) || player.getOpenInventory().getTopInventory().getType() != InventoryType.CRAFTING) return;
            UUID nonce = requests.issue(id, PAGE);
            Consumer<Button> respond = button -> {
                if (!requests.consume(id, nonce, PAGE) || !inLobby(player) || version != gallery.revision(id)) return;
                switch (button.action()) {
                    case PUBLIC -> save.accept(player, false);
                    case PRIVATE -> save.accept(player, true);
                    case VIEW -> show(player, button);
                    case CLOSE -> { }
                }
            };
            if (BedrockFormSupport.isBedrock(player)) {
                boolean sent = BedrockPage.send(player, model,
                        b -> MainThreadPlayerAction.dispatch(plugin, player, () -> respond.accept(b)),
                        () -> requests.invalidate(id, nonce, PAGE));
                if (sent) return;
                requests.invalidate(id, nonce, PAGE);
                player.sendMessage(message(player, "bb.gallery.unavailable"));
                return;
            }
            JavaPage holder = new JavaPage(model, respond);
            player.openInventory(holder.getInventory());
        });
    }

    // Keep Cumulus signatures off the Bukkit listener class for Java-only servers.
    static final class BedrockPage {
        static boolean send(Player player, Page page, Consumer<Button> respond, Runnable close) {
            return BedrockFormSupport.send(player, form(page, respond, close));
        }

        static SimpleForm form(Page page, Consumer<Button> respond, Runnable close) {
            SimpleForm.Builder form = SimpleForm.builder().title(page.title())
                    .content(page.status() + "\n" + page.notice()
                            + (page.empty().isEmpty() ? "" : "\n" + page.empty()));
            page.buttons().forEach(b -> form.button(BedrockButtonText.format(b.label(),
                    b.action() == Action.VIEW ? b.detail() : "")));
            form.validResultHandler(response -> {
                int index = response.clickedButtonId();
                if (index >= 0 && index < page.buttons().size()) respond.accept(page.buttons().get(index));
                else close.run();
            });
            form.closedOrInvalidResultHandler(ignored -> close.run());
            return form.build();
        }
    }

    private static void show(Player player, Button button) {
        Component line = Component.text(button.label() + " · " + button.detail(), NamedTextColor.GOLD);
        if (button.url() != null) {
            Component link = Component.text(" " + button.url(), NamedTextColor.AQUA);
            if (!BedrockFormSupport.isBedrock(player)) link = link.clickEvent(ClickEvent.openUrl("https://" + button.url()));
            line = line.append(link);
        }
        player.sendMessage(line);
    }

    private static final class JavaPage implements InventoryHolder {
        private final Inventory inventory;
        private final Page model;
        private final Consumer<Button> respond;

        JavaPage(Page model, Consumer<Button> respond) {
            this.model = model;
            this.respond = respond;
            inventory = Bukkit.createInventory(this, 27, Component.text(model.title()));
            inventory.setItem(4, item(Material.BOOK, model.status(), model.notice()));
            if (!model.empty().isEmpty()) inventory.setItem(13, item(Material.PAPER, model.empty(), ""));
            for (Button b : model.buttons()) {
                Material material = switch (b.action()) {
                    case VIEW -> Material.ITEM_FRAME;
                    case PUBLIC -> Material.LIME_DYE;
                    case PRIVATE -> Material.ENDER_CHEST;
                    case CLOSE -> Material.BARRIER;
                };
                inventory.setItem(b.slot(), item(material, b.label(), b.detail()));
            }
        }

        private static ItemStack item(Material material, String label, String detail) {
            ItemStack item = new ItemStack(material);
            var meta = item.getItemMeta();
            meta.displayName(Component.text(label, NamedTextColor.GOLD));
            List<Component> lore = new ArrayList<>();
            for (String line : detail.split("(?<=\\.) |(?<=।) ")) {
                if (!line.isBlank()) lore.add(MenuLore.detail(line));
            }
            if (!lore.isEmpty()) meta.lore(lore);
            item.setItemMeta(meta);
            return item;
        }

        @Override public Inventory getInventory() { return inventory; }
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof JavaPage page)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || event.isShiftClick()
                || (!event.isLeftClick() && !event.isRightClick())) return;
        Button button = page.model.atSlot(event.getRawSlot());
        if (button == null) return;
        MainThreadPlayerAction.dispatch(plugin, player, () -> {
            if (player.getOpenInventory().getTopInventory().getHolder() != page) return;
            player.closeInventory();
            page.respond.accept(button);
        });
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof JavaPage) event.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        requests.invalidate(event.getPlayer().getUniqueId());
    }
}
