package com.eduproxx.wolfguard;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.io.BukkitObjectInputStream;
import org.bukkit.util.io.BukkitObjectOutputStream;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.*;

public class WolfGuard extends JavaPlugin implements Listener {

    private static final int MAX_CHESTS = 2;
    private static final int MAX_PACK_SYNERGY = 5;
    private static final String MENU_TITLE = ChatColor.DARK_GRAY + "Gestión del Lobo";
    private static final String CHEST_PREFIX = ChatColor.DARK_GRAY + "Cofre Lobo #";

    private static final String ROLE_SHIELD = "ESCUDO";
    private static final String ROLE_SPEAR = "LANZA";
    private static final String ROLE_POTION = "POCION";

    private NamespacedKey roleKey, chestCountKey;
    private final NamespacedKey[] chestDataKeys = new NamespacedKey[MAX_CHESTS];

    private final Map<UUID, UUID> viewingWolf = new HashMap<>();
    private final Map<UUID, Integer> openChestIndex = new HashMap<>();

    @Override
    public void onEnable() {
        roleKey = new NamespacedKey(this, "wolf_role");
        chestCountKey = new NamespacedKey(this, "wolf_chest_count");
        for (int i = 0; i < MAX_CHESTS; i++) {
            chestDataKeys[i] = new NamespacedKey(this, "wolf_chest_data_" + i);
        }

        getServer().getPluginManager().registerEvents(this, this);
        startPackAndRoleLoop();
        getLogger().info("WolfGuard 1.0 activado correctamente.");
    }

    // 1. Llamado de manada con un Hueso (clic derecho al aire)
    @EventHandler
    public void onBoneWhistle(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR) return;
        ItemStack hand = event.getItem();
        if (hand == null || hand.getType() != Material.BONE) return;

        Player player = event.getPlayer();
        int called = 0;
        for (World world : Bukkit.getWorlds()) {
            for (Wolf wolf : world.getEntitiesByClass(Wolf.class)) {
                if (!wolf.isTamed() || wolf.getOwner() == null) continue;
                if (!wolf.getOwner().getUniqueId().equals(player.getUniqueId())) continue;

                wolf.setSitting(false);
                wolf.teleport(player.getLocation().clone().add(
                        (Math.random() - 0.5) * 2.0, 0.2, (Math.random() - 0.5) * 2.0));
                called++;
            }
        }

        if (called > 0) {
            player.playSound(player.getLocation(), Sound.ENTITY_WOLF_HOWL, 0.9f, 1.2f);
            player.spigot().sendMessage(ChatMessageType.ACTION_BAR,
                    new TextComponent(ChatColor.AQUA + "¡Llamaste a " + called + " lobo(s) de tu manada!"));
        }
    }

    // 2. Equipar hasta 2 cofres o abrir menú (Shift + clic derecho)
    @EventHandler
    public void onInteractWolf(PlayerInteractEntityEvent event) {
        if (!(event.getRightClicked() instanceof Wolf wolf)) return;
        if (!wolf.isTamed() || wolf.getOwner() == null) return;

        Player player = event.getPlayer();
        if (!wolf.getOwner().getUniqueId().equals(player.getUniqueId())) return;

        ItemStack hand = player.getInventory().getItemInMainHand();
        PersistentDataContainer pdc = wolf.getPersistentDataContainer();
        int chestCount = pdc.getOrDefault(chestCountKey, PersistentDataType.INTEGER, 0);

        // Equipar cofre (hasta 2)
        if (hand.getType() == Material.CHEST) {
            event.setCancelled(true);
            if (chestCount >= MAX_CHESTS) {
                player.spigot().sendMessage(ChatMessageType.ACTION_BAR,
                        new TextComponent(ChatColor.YELLOW + "Este lobo ya tiene 2/2 cofres."));
                return;
            }
            int newCount = chestCount + 1;
            pdc.set(chestCountKey, PersistentDataType.INTEGER, newCount);
            if (player.getGameMode() != GameMode.CREATIVE) {
                hand.setAmount(hand.getAmount() - 1);
            }
            player.playSound(wolf.getLocation(), Sound.ENTITY_DONKEY_CHEST, 1.0f, 1.1f);
            player.sendMessage(ChatColor.GREEN + "[WolfGuard] ¡Cofre equipado (" + newCount + "/" + MAX_CHESTS + ")! Shift + clic derecho para abrir el menú.");
            return;
        }

        // Shift + clic derecho -> abrir menú de roles y cofres
        if (player.isSneaking()) {
            event.setCancelled(true);
            openWolfMenu(player, wolf);
        }
    }

    private void openWolfMenu(Player player, Wolf wolf) {
        Inventory inv = Bukkit.createInventory(null, 27, MENU_TITLE);
        PersistentDataContainer pdc = wolf.getPersistentDataContainer();
        String currentRole = pdc.getOrDefault(roleKey, PersistentDataType.STRING, "NINGUNO");
        int chestCount = pdc.getOrDefault(chestCountKey, PersistentDataType.INTEGER, 0);

        // Roles
        inv.setItem(10, createItem(Material.SHIELD,
                ChatColor.AQUA + "Rol: Escudo (Tanque)" + (currentRole.equals(ROLE_SHIELD) ? ChatColor.GREEN + " [ACTIVO]" : ""),
                ChatColor.GRAY + "Más vida, Resistencia II y atrae enemigos."));
        inv.setItem(11, createItem(Material.IRON_SWORD,
                ChatColor.RED + "Rol: Lanza (Ataque)" + (currentRole.equals(ROLE_SPEAR) ? ChatColor.GREEN + " [ACTIVO]" : ""),
                ChatColor.GRAY + "Más daño base, Fuerza I y Velocidad I."));
        inv.setItem(12, createItem(Material.SPLASH_POTION,
                ChatColor.LIGHT_PURPLE + "Rol: Poción (Curandero)" + (currentRole.equals(ROLE_POTION) ? ChatColor.GREEN + " [ACTIVO]" : ""),
                ChatColor.GRAY + "Cura al dueño y lobos aliados cada 5s."));

        // Cofres
        for (int i = 0; i < MAX_CHESTS; i++) {
            int slot = (i == 0) ? 15 : 16;
            if (i < chestCount) {
                inv.setItem(slot, createItem(Material.CHEST, ChatColor.GOLD + "Abrir Cofre #" + (i + 1),
                        ChatColor.GRAY + "27 casillas de almacenamiento."));
            } else {
                inv.setItem(slot, createItem(Material.GRAY_STAINED_GLASS_PANE,
                        ChatColor.GRAY + "Cofre #" + (i + 1) + " (Vacío)",
                        ChatColor.DARK_GRAY + "Clic derecho al lobo con un Cofre"));
            }
        }

        viewingWolf.put(player.getUniqueId(), wolf.getUniqueId());
        player.openInventory(inv);
    }

    @EventHandler
    public void onMenuClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (!event.getView().getTitle().equals(MENU_TITLE)) return;
        event.setCancelled(true);

        UUID wolfId = viewingWolf.get(player.getUniqueId());
        if (wolfId == null) return;
        Entity entity = Bukkit.getEntity(wolfId);
        if (!(entity instanceof Wolf wolf)) return;

        PersistentDataContainer pdc = wolf.getPersistentDataContainer();
        int chestCount = pdc.getOrDefault(chestCountKey, PersistentDataType.INTEGER, 0);

        switch (event.getRawSlot()) {
            case 10 -> applyRole(wolf, player, ROLE_SHIELD);
            case 11 -> applyRole(wolf, player, ROLE_SPEAR);
            case 12 -> applyRole(wolf, player, ROLE_POTION);
            case 15 -> {
                if (chestCount >= 1) openWolfChest(player, wolf, 0);
                return;
            }
            case 16 -> {
                if (chestCount >= 2) openWolfChest(player, wolf, 1);
                return;
            }
            default -> { return; }
        }
        openWolfMenu(player, wolf);
    }

    private void applyRole(Wolf wolf, Player player, String role) {
        wolf.getPersistentDataContainer().set(roleKey, PersistentDataType.STRING, role);
        AttributeInstance maxHp = wolf.getAttribute(Attribute.MAX_HEALTH);
        AttributeInstance dmg = wolf.getAttribute(Attribute.ATTACK_DAMAGE);

        switch (role) {
            case ROLE_SHIELD -> {
                if (maxHp != null) maxHp.setBaseValue(40.0);
                if (dmg != null) dmg.setBaseValue(4.0);
                wolf.setCustomName(ChatColor.AQUA + "[Escudo] Lobo Guardián");
            }
            case ROLE_SPEAR -> {
                if (maxHp != null) maxHp.setBaseValue(24.0);
                if (dmg != null) dmg.setBaseValue(9.0);
                wolf.setCustomName(ChatColor.RED + "[Lanza] Lobo Guardián");
            }
            case ROLE_POTION -> {
                if (maxHp != null) maxHp.setBaseValue(26.0);
                if (dmg != null) dmg.setBaseValue(4.0);
                wolf.setCustomName(ChatColor.LIGHT_PURPLE + "[Poción] Lobo Guardián");
            }
        }
        wolf.setCustomNameVisible(true);
        if (maxHp != null) wolf.setHealth(Math.min(wolf.getHealth(), maxHp.getValue()));
        player.playSound(wolf.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.9f, 1.3f);
    }

    private void openWolfChest(Player player, Wolf wolf, int index) {
        Inventory inv = Bukkit.createInventory(null, 27, CHEST_PREFIX + (index + 1));
        String data = wolf.getPersistentDataContainer().get(chestDataKeys[index], PersistentDataType.STRING);
        if (data != null && !data.isEmpty()) {
            ItemStack[] items = deserializeItems(data);
            if (items != null) inv.setContents(items);
        }
        viewingWolf.put(player.getUniqueId(), wolf.getUniqueId());
        openChestIndex.put(player.getUniqueId(), index);
        player.openInventory(inv);
        player.playSound(wolf.getLocation(), Sound.BLOCK_CHEST_OPEN, 1.0f, 1.0f);
    }

    @EventHandler
    public void onChestClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        if (!event.getView().getTitle().startsWith(CHEST_PREFIX)) return;

        Integer index = openChestIndex.remove(player.getUniqueId());
        UUID wolfId = viewingWolf.remove(player.getUniqueId());
        if (index == null || wolfId == null) return;

        Entity entity = Bukkit.getEntity(wolfId);
        if (!(entity instanceof Wolf wolf)) return;

        wolf.getPersistentDataContainer().set(chestDataKeys[index], PersistentDataType.STRING,
                serializeItems(event.getInventory().getContents()));
        player.playSound(wolf.getLocation(), Sound.BLOCK_CHEST_CLOSE, 1.0f, 1.0f);
    }

    // 3. Bucle cada 5 segundos: sinergia de manada (hasta 5) + pasivas de rol
    private void startPackAndRoleLoop() {
        new BukkitRunnable() {
            @Override
            public void run() {
                for (World world : Bukkit.getWorlds()) {
                    for (Wolf wolf : world.getEntitiesByClass(Wolf.class)) {
                        if (!wolf.isTamed() || wolf.getOwner() == null) continue;
                        UUID ownerId = wolf.getOwner().getUniqueId();
                        String role = wolf.getPersistentDataContainer().getOrDefault(roleKey, PersistentDataType.STRING, "");

                        // Contar lobos cercanos del mismo dueño (máx. 5)
                        int packSize = 0;
                        List<Wolf> allies = new ArrayList<>();
                        for (Entity e : wolf.getNearbyEntities(12, 6, 12)) {
                            if (e instanceof Wolf other && other.isTamed() && other.getOwner() != null
                                    && other.getOwner().getUniqueId().equals(ownerId)) {
                                packSize++;
                                allies.add(other);
                            }
                        }
                        int cappedPack = Math.min(MAX_PACK_SYNERGY, packSize + 1);

                        // Sinergia de manada si hay 2+ lobos juntos
                        if (cappedPack >= 2) {
                            wolf.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 120, cappedPack >= 4 ? 1 : 0, true, false));
                        }

                        // Pasivas por rol
                        switch (role) {
                            case ROLE_SHIELD -> {
                                wolf.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 120, 1, true, false));
                                // Atrae (aggro) a monstruos cercanos hacia el lobo tanque
                                for (Entity e : wolf.getNearbyEntities(8, 4, 8)) {
                                    if (e instanceof Monster m && m.getTarget() instanceof Player p && p.getUniqueId().equals(ownerId)) {
                                        m.setTarget(wolf);
                                    }
                                }
                            }
                            case ROLE_SPEAR -> {
                                wolf.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 120, 0, true, false));
                                wolf.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 120, 0, true, false));
                            }
                            case ROLE_POTION -> {
                                Player owner = Bukkit.getPlayer(ownerId);
                                if (owner != null && owner.getWorld().equals(world)
                                        && owner.getLocation().distanceSquared(wolf.getLocation()) <= 100) {
                                    AttributeInstance maxHp = owner.getAttribute(Attribute.MAX_HEALTH);
                                    if (maxHp != null && owner.getHealth() < maxHp.getValue()) {
                                        owner.setHealth(Math.min(maxHp.getValue(), owner.getHealth() + 2.0));
                                        owner.getWorld().spawnParticle(Particle.HEART, owner.getLocation().add(0, 1.5, 0), 2, 0.3, 0.2, 0.3, 0.02);
                                    }
                                }
                                for (Wolf ally : allies) {
                                    AttributeInstance aMax = ally.getAttribute(Attribute.MAX_HEALTH);
                                    if (aMax != null && ally.getHealth() < aMax.getValue()) {
                                        ally.setHealth(Math.min(aMax.getValue(), ally.getHealth() + 2.0));
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }.runTaskTimer(this, 40L, 100L); // cada 5 segundos
    }

    // 4. Al morir el lobo, suelta sus cofres y todo lo guardado
    @EventHandler
    public void onWolfDeath(EntityDeathEvent event) {
        if (!(event.getEntity() instanceof Wolf wolf)) return;
        PersistentDataContainer pdc = wolf.getPersistentDataContainer();
        int chestCount = pdc.getOrDefault(chestCountKey, PersistentDataType.INTEGER, 0);
        for (int i = 0; i < chestCount; i++) {
            event.getDrops().add(new ItemStack(Material.CHEST));
            String data = pdc.get(chestDataKeys[i], PersistentDataType.STRING);
            if (data != null && !data.isEmpty()) {
                ItemStack[] items = deserializeItems(data);
                if (items != null) {
                    for (ItemStack item : items) {
                        if (item != null && item.getType() != Material.AIR) {
                            event.getDrops().add(item);
                        }
                    }
                }
            }
        }
    }

    private ItemStack createItem(Material mat, String name, String... lore) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(name);
        if (lore.length > 0) meta.setLore(Arrays.asList(lore));
        item.setItemMeta(meta);
        return item;
    }

    private String serializeItems(ItemStack[] items) {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            try (BukkitObjectOutputStream oos = new BukkitObjectOutputStream(baos)) {
                oos.writeInt(items.length);
                for (ItemStack item : items) oos.writeObject(item);
            }
            return Base64.getEncoder().encodeToString(baos.toByteArray());
        } catch (Exception e) {
            return "";
        }
    }

    private ItemStack[] deserializeItems(String base64) {
        try {
            byte[] bytes = Base64.getDecoder().decode(base64);
            try (BukkitObjectInputStream ois = new BukkitObjectInputStream(new ByteArrayInputStream(bytes))) {
                int len = ois.readInt();
                ItemStack[] items = new ItemStack[len];
                for (int i = 0; i < len; i++) items[i] = (ItemStack) ois.readObject();
                return items;
            }
        } catch (Exception e) {
            return null;
        }
    }
}
