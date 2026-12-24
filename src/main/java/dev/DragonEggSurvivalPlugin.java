package dev.dragoneggsurvival;

import com.destroystokyo.paper.event.player.PlayerTeleportEndGatewayEvent;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.ItemDespawnEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@SuppressWarnings("deprecation")
public final class DragonEggSurvivalPlugin extends JavaPlugin implements Listener {

    private NamespacedKey eggKey;
    private UUID owner;
    private String eggState = "NONE";

    private String placedWorld;
    private int placedX;
    private int placedY;
    private int placedZ;

    // 보호 비콘 위치: 월드 UUID:x:y:z
    private final List<String> protectedBeacons = new ArrayList<>();

    // 발자국 위치와 만료 시각(서버가 켜져 있는 틱 기준)
    private final Map<String, Long> footprints = new HashMap<>();

    // 각 발자국의 수평 방향(yaw)
    private final Map<String, Float> footprintDirections = new HashMap<>();

    // 서버가 켜져 있는 동안에만 증가하는 게임 시간
    private long activeTicks = 0L;

    // 발자국 유지 시간: 5 Minecraft days = 120,000 server ticks
    private static final long FOOTPRINT_LIFETIME = 5L * 24000L;
    private static final int MAX_FOOTPRINTS = 100000;

    @Override
    public void onEnable() {
        eggKey = new NamespacedKey(this, "official_dragon_egg");
        loadEggData();
        Bukkit.getPluginManager().registerEvents(this, this);

        // 타이머: 10틱마다 화살표 표시, 200틱마다 만료 데이터 정리,
        // 1200틱마다 파일 저장. 서버가 꺼지면 이 타이머도 멈춥니다.
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            activeTicks++;

            if (activeTicks % 10L == 0L) {
                renderFootprints();
            }

            if (activeTicks % 200L == 0L) {
                Iterator<Map.Entry<String, Long>> iterator = footprints.entrySet().iterator();
                while (iterator.hasNext()) {
                    Map.Entry<String, Long> entry = iterator.next();
                    if (entry.getValue() <= activeTicks) {
                        footprintDirections.remove(entry.getKey());
                        iterator.remove();
                    }
                }
            }

            if (activeTicks % 1200L == 0L) {
                saveEggData();
            }
        }, 1L, 1L);

        getLogger().info("드래곤에그 서바이벌이 시작되었습니다.");
    }

    @Override
    public void onDisable() {
        saveEggData();
        getLogger().info("드래곤에그 서바이벌이 종료되었습니다.");
    }

    private ItemStack createOfficialEgg() {
        ItemStack egg = new ItemStack(Material.DRAGON_EGG);
        ItemMeta meta = egg.getItemMeta();
        meta.setDisplayName(ChatColor.LIGHT_PURPLE + "공식 드래곤 알");
        meta.setLore(List.of(
                ChatColor.GRAY + "드래곤에그 서바이벌의 공식 알",
                ChatColor.GRAY + "이 알의 소유자가 생존의 중심입니다."
        ));
        meta.getPersistentDataContainer().set(
                eggKey, PersistentDataType.BYTE, (byte) 1
        );
        egg.setItemMeta(meta);
        return egg;
    }

    private boolean isOfficialEgg(ItemStack item) {
        if (item == null || item.getType() != Material.DRAGON_EGG) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(
                eggKey, PersistentDataType.BYTE
        );
    }

    private void setOwner(Player player) {
        owner = player.getUniqueId();
        eggState = "CARRIED";
        clearPlacedLocation();
        saveEggData();
    }

    private void clearPlacedLocation() {
        placedWorld = null;
        placedX = 0;
        placedY = 0;
        placedZ = 0;
    }

    private void saveEggData() {
        getConfig().set("egg.state", eggState);
        getConfig().set("egg.owner", owner == null ? null : owner.toString());
        getConfig().set("egg.world", placedWorld);
        getConfig().set("egg.x", placedX);
        getConfig().set("egg.y", placedY);
        getConfig().set("egg.z", placedZ);
        getConfig().set("beacons", new ArrayList<>(protectedBeacons));

        getConfig().set("footprints.activeTicks", activeTicks);

        // 기존 발자국 데이터를 지우고 현재 데이터를 기록합니다.
        getConfig().set("footprints.points", null);
        for (Map.Entry<String, Long> entry : footprints.entrySet()) {
            getConfig().set("footprints.points." + entry.getKey(), entry.getValue());
        }

        // 화살표 방향도 함께 저장해 재시작 후 복원합니다.
        getConfig().set("footprints.directions", null);
        for (Map.Entry<String, Float> entry : footprintDirections.entrySet()) {
            getConfig().set("footprints.directions." + entry.getKey(), entry.getValue());
        }

        saveConfig();
    }

    private void loadEggData() {
        eggState = getConfig().getString("egg.state", "NONE");
        String ownerText = getConfig().getString("egg.owner");
        owner = null;
        if (ownerText != null) {
            try {
                owner = UUID.fromString(ownerText);
            } catch (IllegalArgumentException exception) {
                throw new IllegalStateException(
                        "저장된 알 소유자 데이터가 손상되었습니다.", exception
                );
            }
        }

        placedWorld = getConfig().getString("egg.world");
        placedX = getConfig().getInt("egg.x");
        placedY = getConfig().getInt("egg.y");
        placedZ = getConfig().getInt("egg.z");

        protectedBeacons.clear();
        protectedBeacons.addAll(getConfig().getStringList("beacons"));

        activeTicks = getConfig().getLong("footprints.activeTicks", 0L);
        footprints.clear();
        footprintDirections.clear();

        ConfigurationSection pointSection =
                getConfig().getConfigurationSection("footprints.points");
        if (pointSection != null) {
            for (String key : pointSection.getKeys(false)) {
                long expiry = getConfig().getLong("footprints.points." + key);
                if (expiry > activeTicks) {
                    footprints.put(key, expiry);
                }
            }
        }

        ConfigurationSection directionSection =
                getConfig().getConfigurationSection("footprints.directions");
        if (directionSection != null) {
            for (String key : directionSection.getKeys(false)) {
                if (footprints.containsKey(key)) {
                    footprintDirections.put(
                            key,
                            (float) getConfig().getDouble("footprints.directions." + key)
                    );
                }
            }
        }
    }

    private boolean isOfficialBlock(Block block) {
        if (!"PLACED".equals(eggState) || placedWorld == null) {
            return false;
        }
        return block.getType() == Material.DRAGON_EGG
                && block.getWorld().getUID().toString().equals(placedWorld)
                && block.getX() == placedX
                && block.getY() == placedY
                && block.getZ() == placedZ;
    }

    private String beaconKey(Location location) {
        return location.getWorld().getUID() + ":"
                + location.getBlockX() + ":"
                + location.getBlockY() + ":"
                + location.getBlockZ();
    }

    private boolean isProtectedBeacon(Block block) {
        return block.getType() == Material.BEACON
                && protectedBeacons.contains(beaconKey(block.getLocation()));
    }

    private boolean playerHasOfficialEgg(Player player) {
        PlayerInventory inventory = player.getInventory();
        for (ItemStack item : inventory.getStorageContents()) {
            if (isOfficialEgg(item)) {
                return true;
            }
        }
        return isOfficialEgg(inventory.getItemInOffHand());
    }

    private void removeOfficialEggFromInventory(Player player) {
        PlayerInventory inventory = player.getInventory();
        ItemStack[] contents = inventory.getStorageContents();
        for (int slot = 0; slot < contents.length; slot++) {
            if (isOfficialEgg(contents[slot])) {
                contents[slot] = null;
            }
        }
        inventory.setStorageContents(contents);
        if (isOfficialEgg(inventory.getItemInOffHand())) {
            inventory.setItemInOffHand(null);
        }
    }

    private void placeProtectedBeacon(Location deathLocation) {
        World world = deathLocation.getWorld();
        if (world == null) {
            getLogger().warning("사망 월드를 찾지 못해 비콘을 설치하지 못했습니다.");
            return;
        }

        int startY = Math.max(world.getMinHeight(),
                Math.min(deathLocation.getBlockY(), world.getMaxHeight() - 1));
        // 기존 블록을 덮어쓰지 않고, 사망 위치에서 위쪽 빈 공간을 찾습니다.
        for (int y = startY; y < Math.min(world.getMaxHeight(), startY + 12); y++) {
            Block candidate = world.getBlockAt(
                    deathLocation.getBlockX(), y, deathLocation.getBlockZ()
            );
            if (candidate.getType().isAir()) {
                candidate.setType(Material.BEACON, false);
                protectedBeacons.add(beaconKey(candidate.getLocation()));
                getLogger().info("보호 비콘 설치: " + world.getName() + " "
                        + candidate.getX() + " " + candidate.getY() + " "
                        + candidate.getZ());
                return;
            }
        }
        getLogger().warning("사망 위치 근처에 빈 공간이 없어 보호 비콘을 설치하지 못했습니다.");
    }

    @EventHandler
    public void onEggPlace(BlockPlaceEvent event) {
        if (!isOfficialEgg(event.getItemInHand())) {
            return;
        }
        Block block = event.getBlockPlaced();
        if (block.getType() != Material.DRAGON_EGG) {
            return;
        }
        placedWorld = block.getWorld().getUID().toString();
        placedX = block.getX();
        placedY = block.getY();
        placedZ = block.getZ();
        eggState = "PLACED";
        saveEggData();
        event.getPlayer().sendMessage(
                ChatColor.LIGHT_PURPLE + "공식 드래곤 알을 설치했습니다."
        );
    }

    @EventHandler
    public void onProtectedBlockBreak(BlockBreakEvent event) {
        if (isOfficialBlock(event.getBlock())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(
                    ChatColor.RED + "공식 드래곤 알은 파괴할 수 없습니다."
            );
            return;
        }
        if (isProtectedBeacon(event.getBlock())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(
                    ChatColor.RED + "사망 위치의 보호 비콘은 파괴할 수 없습니다."
            );
        }
    }

    @EventHandler
    public void onEggInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Block block = event.getClickedBlock();
        if (block == null || !isOfficialBlock(block)) {
            return;
        }

        event.setCancelled(true);
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Player player = event.getPlayer();
        if (player.getInventory().getItemInMainHand().getType() != Material.AIR) {
            player.sendMessage(
                    ChatColor.YELLOW + "빈손으로 드래곤 알을 클릭해야 합니다."
            );
            return;
        }
        block.setType(Material.AIR, false);
        Map<Integer, ItemStack> leftovers =
                player.getInventory().addItem(createOfficialEgg());
        for (ItemStack leftover : leftovers.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), leftover);
        }

        setOwner(player);
        player.sendMessage(
                ChatColor.LIGHT_PURPLE + "드래곤 알의 새로운 소유자가 되었습니다!"
        );
    }

    @EventHandler
    public void onEggPickup(EntityPickupItemEvent event) {
        Item item = event.getItem();
        if (!isOfficialEgg(item.getItemStack())) {
            return;
        }

        Entity entity = event.getEntity();
        if (!(entity instanceof Player player)) {
            event.setCancelled(true);
            return;
        }
        if (event.isCancelled()) {
            return;
        }
        // 실제 인벤토리에 들어갔는지 다음 틱에 확인합니다.
        Bukkit.getScheduler().runTask(this, () -> {
            if (player.isOnline() && playerHasOfficialEgg(player)) {
                setOwner(player);
                player.sendMessage(
                        ChatColor.LIGHT_PURPLE + "드래곤 알의 소유권을 획득했습니다!"
                );
            }
        });
    }

    @EventHandler
    public void onOwnerDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (!"CARRIED".equals(eggState)
                || owner == null
                || !owner.equals(player.getUniqueId())) {
            return;
        }
        boolean inInventory = playerHasOfficialEgg(player);
        boolean inDeathDrops = event.getDrops().stream().anyMatch(this::isOfficialEgg);
        // 상자나 셜커 상자 안에 보관한 알은 소지한 것으로 취급하지 않습니다.
        if (!inInventory && !inDeathDrops) {
            return;
        }

        // 기존 사망 드롭과 인벤토리에서 공식 알을 제거하고 정확히 하나만 생성합니다.
        removeOfficialEggFromInventory(player);
        event.getDrops().removeIf(this::isOfficialEgg);
        Item droppedEgg = player.getWorld().dropItemNaturally(
                player.getLocation(), createOfficialEgg()
        );
        droppedEgg.setPickupDelay(20);

        owner = null;
        eggState = "DROPPED";
        clearPlacedLocation();
        placeProtectedBeacon(player.getLocation());
        saveEggData();
        Bukkit.broadcastMessage(
                ChatColor.LIGHT_PURPLE + "[드래곤알 서바이벌] "
                        + ChatColor.WHITE + player.getName()
                        + "님이 드래곤 알을 떨어뜨렸습니다!"
        );
    }

    @EventHandler
    public void onOfficialEggDespawn(ItemDespawnEvent event) {
        if (isOfficialEgg(event.getEntity().getItemStack())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onOfficialEggDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Item item
                && isOfficialEgg(item.getItemStack())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onBeaconBurn(BlockBurnEvent event) {
        if (isProtectedBeacon(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onEntityExplosion(EntityExplodeEvent event) {
        event.blockList().removeIf(this::isProtectedBeacon);
    }

    @EventHandler
    public void onBlockExplosion(BlockExplodeEvent event) {
        event.blockList().removeIf(this::isProtectedBeacon);
    }

    private boolean hasOfficialEggInCarriedInventory(Player player) {
        for (ItemStack item : player.getInventory().getStorageContents()) {
            if (isOfficialEgg(item)) {
                return true;
            }
        }
        return isOfficialEgg(player.getInventory().getItemInOffHand());
    }

    private void denyPortalTravel(Player player, Cancellable event) {
        if (!hasOfficialEggInCarriedInventory(player)) {
            return;
        }

        event.setCancelled(true);
        player.sendMessage(
                ChatColor.RED
                        + "공식 드래곤 알을 소지한 동안에는 네더와 엔드로 이동할 수 없습니다!"
        );
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPortalTravel(PlayerPortalEvent event) {
        denyPortalTravel(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEndGatewayTravel(PlayerTeleportEndGatewayEvent event) {
        denyPortalTravel(event.getPlayer(), event);
    }

    @EventHandler(ignoreCancelled = true)
    public void onOwnerMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();

        // 공식 알 소유자이며 실제로 알을 소지하고 있는지 확인
        if (owner == null
                || !owner.equals(player.getUniqueId())
                || !hasOfficialEggInCarriedInventory(player)) {
            return;
        }

        // 탑승 중에는 발자국 생성 중지
        if (player.isInsideVehicle()) {
            return;
        }

        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null || !from.getWorld().equals(to.getWorld())) {
            return;
        }

        double dx = to.getX() - from.getX();
        double dy = to.getY() - from.getY();
        double dz = to.getZ() - from.getZ();

        // 머리 회전만으로 새 발자국을 만들지 않고 실제 이동만 기록
        if (dx * dx + dy * dy + dz * dz < 0.0025) {
            return;
        }

        // 공중을 포함한 3차원 위치
        String key = to.getWorld().getUID() + ":"
                + to.getBlockX() + ":"
                + to.getBlockY() + ":"
                + to.getBlockZ();

        if (!footprints.containsKey(key) && footprints.size() >= MAX_FOOTPRINTS) {
            return;
        }

        footprints.put(key, activeTicks + FOOTPRINT_LIFETIME);

        // 현재 요청된 화살표는 수평 방향(yaw)을 가리킵니다.
        float yaw;
        if (Math.abs(dx) + Math.abs(dz) < 0.001) {
            yaw = player.getLocation().getYaw();
        } else {
            yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        }
        footprintDirections.put(key, yaw);
    }

    // 낮에만, 덮이지 않은 발자국을 밝은 보라색 화살표로 표시합니다.
    private void renderFootprints() {
        World overworld = Bukkit.getWorlds().stream()
                .filter(world -> world.getEnvironment() == World.Environment.NORMAL)
                .findFirst()
                .orElse(null);

        // 오버월드 시계를 기준으로 밤이면 지하와 공중을 포함해 모두 숨깁니다.
        if (overworld != null) {
            long time = overworld.getTime();
            if (time >= 13000L && time < 23000L) {
                return;
            }
        }

        Particle.DustOptions purple =
                new Particle.DustOptions(Color.fromRGB(225, 75, 255), 2.2f);

        for (Map.Entry<String, Long> entry : footprints.entrySet()) {
            String key = entry.getKey();
            if (entry.getValue() <= activeTicks) {
                continue;
            }

            Float yaw = footprintDirections.get(key);
            if (yaw == null) {
                continue;
            }

            String[] parts = key.split(":");
            if (parts.length != 4) {
                continue;
            }

            try {
                UUID worldId = UUID.fromString(parts[0]);
                int x = Integer.parseInt(parts[1]);
                int y = Integer.parseInt(parts[2]);
                int z = Integer.parseInt(parts[3]);

                World world = Bukkit.getWorld(worldId);
                if (world == null || !world.isChunkLoaded(x >> 4, z >> 4)) {
                    continue;
                }

                // 발자국 좌표 칸에 블록이 있으면 가려진 것으로 처리합니다.
                if (!world.getBlockAt(x, y, z).getType().isAir()) {
                    continue;
                }

                Location center = new Location(world, x + 0.5, y + 0.12, z + 0.5);
                boolean hasViewerNearby = false;
                for (Player viewer : world.getPlayers()) {
                    if (viewer.getLocation().distanceSquared(center) <= 48.0 * 48.0) {
                        hasViewerNearby = true;
                        break;
                    }
                }
                if (!hasViewerNearby) {
                    continue;
                }

                double angle = Math.toRadians(yaw);
                double forwardX = -Math.sin(angle);
                double forwardZ = Math.cos(angle);
                double sideX = -forwardZ;
                double sideZ = forwardX;

                // 화살대
                for (double distance = -0.18; distance <= 0.19; distance += 0.09) {
                    spawnArrowParticle(
                            world,
                            center.getX() + forwardX * distance,
                            center.getY(),
                            center.getZ() + forwardZ * distance,
                            purple
                    );
                }

                // 화살촉의 양쪽 날개
                double tipX = center.getX() + forwardX * 0.30;
                double tipZ = center.getZ() + forwardZ * 0.30;
                for (int step = 0; step <= 3; step++) {
                    double fraction = step / 3.0;
                    double back = 0.15 * fraction;
                    double side = 0.14 * fraction;

                    spawnArrowParticle(
                            world,
                            tipX - forwardX * back + sideX * side,
                            center.getY(),
                            tipZ - forwardZ * back + sideZ * side,
                            purple
                    );
                    spawnArrowParticle(
                            world,
                            tipX - forwardX * back - sideX * side,
                            center.getY(),
                            tipZ - forwardZ * back - sideZ * side,
                            purple
                    );
                }
            } catch (IllegalArgumentException exception) {
                getLogger().warning("잘못된 발자국 데이터: " + key);
            }
        }
    }

    private void spawnArrowParticle(
            World world,
            double x,
            double y,
            double z,
            Particle.DustOptions purple
    ) {
        world.spawnParticle(
                Particle.DUST,
                x, y, z,
                1,
                0.0, 0.0, 0.0,
                0.0,
                purple
        );
    }

    @Override
    public boolean onCommand(
            CommandSender sender,
            Command command,
            String label,
            String[] args
    ) {
        if (!command.getName().equalsIgnoreCase("des")) {
            return false;
        }
        if (args.length >= 2
                && args[0].equalsIgnoreCase("egg")
                && args[1].equalsIgnoreCase("start")) {
            if (!sender.hasPermission("dragoneggsurvival.admin")) {
                sender.sendMessage(ChatColor.RED + "관리자만 사용할 수 있습니다.");
                return true;
            }
            if (args.length < 3) {
                sender.sendMessage(
                        ChatColor.YELLOW + "사용법: /des egg start <플레이어>"
                );
                return true;
            }
            if (!"NONE".equals(eggState)) {
                sender.sendMessage(
                        ChatColor.RED + "공식 드래곤 알이 이미 존재합니다."
                );
                return true;
            }
            Player target = Bukkit.getPlayerExact(args[2]);
            if (target == null) {
                sender.sendMessage(
                        ChatColor.RED + "해당 플레이어가 온라인 상태가 아닙니다."
                );
                return true;
            }
            Map<Integer, ItemStack> leftovers =
                    target.getInventory().addItem(createOfficialEgg());
            for (ItemStack leftover : leftovers.values()) {
                target.getWorld().dropItemNaturally(target.getLocation(), leftover);
            }
            setOwner(target);
            sender.sendMessage(
                    ChatColor.GREEN + target.getName()
                            + "님에게 공식 드래곤 알을 지급했습니다."
            );
            target.sendMessage(
                    ChatColor.LIGHT_PURPLE + "당신이 최초의 드래곤 알 소유자입니다!"
            );
            return true;
        }
        if (args.length >= 2
                && args[0].equalsIgnoreCase("egg")
                && args[1].equalsIgnoreCase("status")) {
            String ownerName = "없음";
            if (owner != null) {
                OfflinePlayer offlinePlayer = Bukkit.getOfflinePlayer(owner);
                ownerName = offlinePlayer.getName() != null
                        ? offlinePlayer.getName()
                        : owner.toString();
            }
            sender.sendMessage(
                    ChatColor.LIGHT_PURPLE + "===== 드래곤 알 상태 ====="
            );
            sender.sendMessage(ChatColor.WHITE + "상태: " + eggState);
            sender.sendMessage(ChatColor.WHITE + "소유자: " + ownerName);
            sender.sendMessage(
                    ChatColor.WHITE + "보호 비콘 수: " + protectedBeacons.size()
            );
            return true;
        }
        sender.sendMessage(
                ChatColor.LIGHT_PURPLE + "드래곤에그 서바이벌 명령어"
        );
        sender.sendMessage(
                ChatColor.WHITE + "/des egg start <플레이어> - 최초 알 지급"
        );
        sender.sendMessage(
                ChatColor.WHITE + "/des egg status - 알 상태 확인"
        );
        return true;
    }
}
