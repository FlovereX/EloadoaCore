package dev.eloadoa.core.paper;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import java.lang.reflect.Method;
import java.math.BigDecimal;

/** Bind the exact EssentialsX 2.22.1 read-side methods without requiring Essentials at Core startup. */
final class EssentialsPriceSource implements MarketCatalog.Source {
    private final Plugin plugin;
    private final Method getWorth, getPrice, getSettings, stackRequired, currencySymbol, currencySuffixed;

    EssentialsPriceSource(Plugin plugin) throws ReflectiveOperationException {
        this.plugin = plugin;
        ClassLoader loader = plugin.getClass().getClassLoader();
        Class<?> api = Class.forName("com.earth2me.essentials.IEssentials", false, loader);
        Class<?> worth = Class.forName("com.earth2me.essentials.Worth", false, loader);
        Class<?> settings = Class.forName("com.earth2me.essentials.ISettings", false, loader);
        if (!api.isInstance(plugin) || !plugin.isEnabled()) throw new IllegalStateException("EssentialsX unavailable");
        getWorth = api.getMethod("getWorth");
        getPrice = worth.getMethod("getPrice", api, ItemStack.class);
        getSettings = api.getMethod("getSettings");
        stackRequired = settings.getMethod("isTradeInStacks", Material.class);
        currencySymbol = settings.getMethod("getCurrencySymbol");
        currencySuffixed = settings.getMethod("isCurrencySymbolSuffixed");
    }

    @Override public MarketCatalog.Price quote(String name) throws ReflectiveOperationException {
        if (!plugin.isEnabled()) throw new IllegalStateException("EssentialsX disabled");
        Material material = Material.valueOf(name);
        if (material.isAir() || !material.isItem() || material.isLegacy()) return null;
        Object result = getPrice.invoke(getWorth.invoke(plugin), plugin, new ItemStack(material));
        if (result == null) return null;
        if (!(result instanceof BigDecimal value)) throw new IllegalStateException("Unexpected EssentialsX price");
        if (value.signum() < 0) return null;
        // Prevent unreasonable configuration values from producing oversized item lore.
        if (value.precision() > 40 || Math.abs((long)value.scale()) > 20) throw new IllegalArgumentException("Invalid EssentialsX price magnitude");
        Object settings = getSettings.invoke(plugin);
        String symbol = (String)currencySymbol.invoke(settings);
        if (symbol == null || symbol.length() > 32) throw new IllegalArgumentException("Invalid currency symbol");
        return new MarketCatalog.Price(name, value, material.getMaxStackSize(),
                (Boolean)stackRequired.invoke(settings, material), symbol, (Boolean)currencySuffixed.invoke(settings));
    }
}
