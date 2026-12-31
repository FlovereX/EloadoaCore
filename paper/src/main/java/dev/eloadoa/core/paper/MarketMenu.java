package dev.eloadoa.core.paper;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.logging.Level;

/** Market is a directory, not a shop. It never sells, removes or grants anything. */
final class MarketMenu implements Listener, CommandExecutor {
    private static final String PERMISSION = "eloadoa.core.market";
    private static final TextColor GOLD = TextColor.color(0xE9B75B), PURPLE = TextColor.color(0xB18DF4);
    private static final int PAGE_SIZE = 28;
    private final JavaPlugin plugin;
    private final Set<String> survivalWorlds;
    private final IntSupplier phase;
    private final boolean enabled;
    private final MarketCatalog catalog;
    private boolean warned;
    private final org.bukkit.scheduler.BukkitTask task;

    MarketMenu(JavaPlugin plugin, Set<String> survivalWorlds, IntSupplier phase, boolean enabled) {
        this.plugin = plugin; this.survivalWorlds = Set.copyOf(survivalWorlds); this.phase = phase; this.enabled = enabled;
        List<String> materials = Arrays.stream(Material.values())
                .filter(m -> !m.isLegacy() && !m.isAir() && m.isItem()).map(Material::name).toList();
        catalog = new MarketCatalog(materials, () -> System.nanoTime()/1_000_000L, () -> {
            Plugin essentials = plugin.getServer().getPluginManager().getPlugin("Essentials");
            if (essentials == null || !essentials.isEnabled()) throw new IllegalStateException("EssentialsX not enabled");
            return new EssentialsPriceSource(essentials);
        }, 15_000);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
        Objects.requireNonNull(plugin.getCommand("market")).setExecutor(this);
    }

    private boolean allowed(Player player) {
        return enabled && player.hasPermission("eloadoa.core.use") && player.hasPermission(PERMISSION);
    }
    private boolean inSurvival(Player p) {
        return survivalWorlds.contains(p.getWorld().getName()) && p.getGameMode() == GameMode.SURVIVAL;
    }
    private boolean canSell(Player p) {
        return plugin.getServer().getPluginManager().isPluginEnabled("Essentials") && inSurvival(p) && p.hasPermission("essentials.sell") && p.hasPermission("essentials.sell.hand");
    }
    private boolean auctionReady(Player p) {
        return inSurvival(p) && phase.getAsInt() == 5 && p.hasPermission("auctionhouse.ah")
                && plugin.getServer().getPluginManager().isPluginEnabled("AuctionHouse");
    }
    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) { sender.sendMessage("This command is player-only."); return true; }
        if (args.length != 0) { message(p, "Use /market or /sellprices."); return true; }
        if (!allowed(p)) { message(p, "Market directory is unavailable to you."); return true; }
        open(p, 0); return true;
    }
    void open(Player p, int page) {
        if (!allowed(p)) { message(p, "Market directory is unavailable to you."); return; }
        catalog.request();
        reportFailure();
        render(p, page);
    }
    private static final class View implements InventoryHolder {
        final UUID viewer; final int page; final boolean waiting;
        final Map<Integer, Consumer<Player>> actions = new HashMap<>();
        Inventory inventory;
        View(UUID viewer, int page, boolean waiting) { this.viewer=viewer; this.page=page; this.waiting=waiting; }
        @Override public Inventory getInventory() { return inventory; }
    }
    private static Component text(String s, TextColor c) { return Component.text(s,c).decoration(TextDecoration.ITALIC,false); }
    private static void message(Player p,String s) { p.sendMessage(text("ELOADOA",GOLD).decorate(TextDecoration.BOLD).append(text(" » ",NamedTextColor.DARK_GRAY)).append(text(s,NamedTextColor.GRAY))); }
    private static void put(View view, int slot, Material type, String title, TextColor color, Consumer<Player> action, String... lore) {
        ItemStack item = new ItemStack(type);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(text(title,color).decorate(TextDecoration.BOLD));
        meta.lore(Arrays.stream(lore).map(s -> text(s,NamedTextColor.GRAY)).toList());
        item.setItemMeta(meta);
        view.inventory.setItem(slot,item);
        if (action != null) view.actions.put(slot,action);
    }
    private void render(Player p, int requested) {
        if (!allowed(p)) return;
        var snapshot = catalog.snapshot();
        int page = Math.clamp(requested,0,snapshot.lastPage(PAGE_SIZE));
        View view = new View(p.getUniqueId(),page,snapshot.state()==MarketCatalog.State.LOADING);
        view.inventory = Bukkit.createInventory(view,54,text("ELOADOA / ",GOLD).append(text("MARKET",PURPLE).decorate(TextDecoration.BOLD)));
        for (int i=0;i<54;i++) if(i<9 || i>=45 || i%9==0 || i%9==8)
            put(view,i,Material.GRAY_STAINED_GLASS_PANE," ",NamedTextColor.GRAY,null);
        put(view,4,Material.GOLD_INGOT,"Server Buyback",GOLD,null,
                canSell(p)?"Use /sell hand in survival.":"Directory only here; selling is restricted.",
                "Base prices from EssentialsX; not player-shop prices.",
                "Actual payout may vary with configured multipliers.",
                "Check the held item with /worth hand.");
        if (snapshot.state()==MarketCatalog.State.LOADING) {
            put(view,22,Material.CLOCK,"Checking prices...",PURPLE,null,"Reading the live EssentialsX catalog.");
        } else if (snapshot.state()==MarketCatalog.State.UNAVAILABLE) {
            put(view,22,Material.REDSTONE,"Prices unavailable",NamedTextColor.RED,null,
                    "EssentialsX did not return a valid catalog.","Try refresh later or contact staff.","No cached or invented prices are shown.");
        } else if (snapshot.prices().isEmpty()) {
            put(view,22,Material.PAPER,"No server buyback prices",GOLD,null,"Trade directly with other players.");
        } else {
            int i=0;
            for (var price : snapshot.page(page,PAGE_SIZE)) {
                int slot=10+(i/7)*9+i%7; i++;
                Material type=Material.valueOf(price.material());
                String label=Arrays.stream(price.material().toLowerCase(Locale.ROOT).split("_"))
                        .map(word->Character.toUpperCase(word.charAt(0))+word.substring(1)).reduce((a,b)->a+" "+b).orElse(price.material());
                String unit=price.format(price.unit());
                String stack=price.format(price.stack());
                put(view,slot,type,label,price.unit().signum()==0?GOLD:NamedTextColor.GREEN,null,
                    "Base price: "+unit+" per item", "Full stack ("+price.stackSize()+"): "+stack,
                    price.unit().signum()==0?"No money earned at this base price.":price.stackOnly()?"Full stacks required; use /sell hand 1s when eligible.":canSell(p)?"Hold eligible items and use /sell hand.":"Sell only in eligible survival worlds.",
                    "Named or special items may be rejected.");
            }
        }
        if(page>0)put(view,45,Material.SPECTRAL_ARROW,"Previous page",GOLD,u->open(u,page-1));
        put(view,46,Material.BOOK,"Player guide",PURPLE,u->{u.closeInventory();u.performCommand("guide");});
        put(view,47,Material.CLOCK,"Refresh prices",GOLD,u->open(u,page),"Shared catalog refreshes at most every 15 seconds.","Page "+(page+1)+"/"+(snapshot.lastPage(PAGE_SIZE)+1));
        put(view,48,Material.PAPER,"How to sell",NamedTextColor.GREEN,u->{u.closeInventory();message(u,"Use /worth hand to check your held item. /sell hand sells eligible items when permitted. /pay <player> <amount> transfers money.");},
                "Trade only ordinary eligible items.", "The menu never sells or takes items.");
        put(view,49,Material.BARRIER,"Close",NamedTextColor.RED,Player::closeInventory);
        put(view,50,Material.CHEST,"Player shops",PURPLE,u->{u.closeInventory();message(u,"Visit a player-run QuickShop and follow its shop sign and chat instructions. Players set their own prices.");},"Buy and sell at player-run QuickShops.","Player-shop prices are independent.");
        int built = phase.getAsInt();
        boolean auction = auctionReady(p);
        put(view,51,Material.ENDER_CHEST,auction?"Auction House":"Auction House - unavailable",
                auction?NamedTextColor.GREEN:NamedTextColor.RED,this::auction,
                built<0?"Foreman status unavailable.":built<5?"Unlocks after Foreman phase 5 is built.":auction?"Click to open /ah.":"Phase 5 built; survival access still required.",
                auction?"Existing Auction House rules apply.":"Click for project progress or access guidance.");
        if(page<snapshot.lastPage(PAGE_SIZE))put(view,53,Material.SPECTRAL_ARROW,"Next page",GOLD,u->open(u,page+1));
        p.openInventory(view.inventory);
    }
    private void auction(Player p) {
        p.closeInventory();
        if (auctionReady(p)) p.performCommand("ah");
        else if (phase.getAsInt() >= 0 && phase.getAsInt() < 5) {
            message(p,"The Auction House unlocks after Foreman phase 5 is built.");
            p.performCommand("project");
        } else message(p,"Auction House unavailable here. Check /project and use /ah in survival when permitted.");
    }
    private void reportFailure() {
        Exception e=catalog.failure();
        if (e!=null && !warned) {
            warned=true;
            plugin.getLogger().log(Level.WARNING,"Market prices unavailable; the directory will retry after its cooldown.",e);
        } else if (catalog.snapshot().state()==MarketCatalog.State.READY) warned=false;
    }
    private void tick() {
        if (!catalog.tick()) return;
        reportFailure();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof View v && v.waiting && allowed(p) && p.getUniqueId().equals(v.viewer))
                render(p,v.page);
        }
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof View v)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player p) || !allowed(p) || !p.getUniqueId().equals(v.viewer)
            || event.getClick()!=ClickType.LEFT || event.getRawSlot()<0 || event.getRawSlot()>=54) return;
        Consumer<Player> action=v.actions.get(event.getRawSlot());
        if (action!=null) Bukkit.getScheduler().runTask(plugin,()->{
            if(p.isOnline()&&allowed(p)&&p.getOpenInventory().getTopInventory().getHolder()==v) action.accept(p);
        });
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void drag(InventoryDragEvent event) {
        if(event.getView().getTopInventory().getHolder() instanceof View)event.setCancelled(true);
    }
    @EventHandler public void worldChange(PlayerChangedWorldEvent event) {
        if(event.getPlayer().getOpenInventory().getTopInventory().getHolder() instanceof View)event.getPlayer().closeInventory();
    }
    @EventHandler public void dependencyDisabled(PluginDisableEvent event) {
        if(event.getPlugin().getName().equals("Essentials")) { catalog.invalidate(); closeViews(); }
    }
    @EventHandler public void dependencyEnabled(PluginEnableEvent event) {
        if(event.getPlugin().getName().equals("Essentials")) catalog.invalidate();
    }
    private void closeViews() {
        for(Player p:Bukkit.getOnlinePlayers())if(p.getOpenInventory().getTopInventory().getHolder() instanceof View)p.closeInventory();
    }
    void close() { task.cancel(); closeViews(); catalog.invalidate(); }
}
