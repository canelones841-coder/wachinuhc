package com.example.uhc

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.*
import org.bukkit.attribute.Attribute
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.TabExecutor
import org.bukkit.enchantments.Enchantment
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityExplodeEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.player.PlayerItemConsumeEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.inventory.*
import org.bukkit.inventory.meta.SkullMeta
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.java.JavaPlugin
import org.bukkit.potion.PotionEffect
import org.bukkit.potion.PotionEffectType
import org.bukkit.scheduler.BukkitTask
import org.bukkit.scoreboard.Team
import org.bukkit.util.Vector
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

enum class Scenario { CUT_CLEAN, TIMBER, HASTEY_BOYS, TIME_BOMB, NO_FALL, FIRE_LESS }

class UHCPlugin : JavaPlugin(), Listener, TabExecutor {
    private val teams = linkedMapOf<Int, MutableSet<UUID>>()
    private val teamOf = mutableMapOf<UUID, Int>()
    private val colors = listOf(NamedTextColor.RED, NamedTextColor.BLUE, NamedTextColor.GREEN, NamedTextColor.YELLOW, NamedTextColor.LIGHT_PURPLE, NamedTextColor.AQUA, NamedTextColor.GOLD, NamedTextColor.DARK_GREEN, NamedTextColor.DARK_AQUA, NamedTextColor.WHITE, NamedTextColor.GRAY, NamedTextColor.DARK_PURPLE)
    private val scenarios = Scenario.entries.associateWith { false }.toMutableMap()
    private lateinit var goldenHeadKey: NamespacedKey
    private lateinit var lightAppleKey: NamespacedKey
    private lateinit var guiIdKey: NamespacedKey
    private lateinit var guiIndexKey: NamespacedKey
    private var running = false
    private var borderTask: BukkitTask? = null
    private val bombTasks = mutableMapOf<UUID, BukkitTask>()

    override fun onEnable() {
        saveDefaultConfig()
        goldenHeadKey = NamespacedKey(this, "golden_head")
        lightAppleKey = NamespacedKey(this, "light_apple")
        guiIdKey = NamespacedKey(this, "gui_id")
        guiIndexKey = NamespacedKey(this, "gui_index")
        getCommand("teams")?.setExecutor(this)
        getCommand("uhc")?.setExecutor(this)
        getCommand("uhc")?.tabCompleter = this
        server.pluginManager.registerEvents(this, this)
        Scenario.entries.forEach { scenarios[it] = config.getBoolean("scenarios.${it.name}", false) }
        restoreTeams()
        rebuildScoreboard()
        registerRecipes()
        logger.info("UHC habilitado.")
    }

    override fun onDisable() {
        borderTask?.cancel()
        bombTasks.values.forEach { it.cancel() }
        persistTeams()
    }

    private fun msg(sender: CommandSender, text: String, color: NamedTextColor = NamedTextColor.GOLD) {
        sender.sendMessage(Component.text("[UHC] $text", color))
    }

    private fun teamSize() = config.getInt("team-size", 2).coerceAtLeast(1)
    private fun teamsCount() = config.getInt("teams-count", 12).coerceAtLeast(1)
    private fun maxPlayers() = teamSize() * teamsCount()

    private fun ensureTeam(id: Int): MutableSet<UUID> = teams.getOrPut(id) { linkedSetOf() }
    private fun freeTeam(): Int? = (0 until teamsCount()).firstOrNull { ensureTeam(it).size < teamSize() }

    private fun addToTeam(player: Player, id: Int): Boolean {
        if (id !in 0 until teamsCount() || ensureTeam(id).size >= teamSize()) return false
        removeFromTeam(player, false)
        ensureTeam(id).add(player.uniqueId)
        teamOf[player.uniqueId] = id
        applyScoreboard(player)
        persistTeams()
        return true
    }

    private fun removeFromTeam(player: Player, save: Boolean = true) {
        val id = teamOf.remove(player.uniqueId) ?: return
        teams[id]?.remove(player.uniqueId)
        server.scoreboardManager.mainScoreboard.getTeam("uhc_$id")?.removeEntry(player.name)
        if (save) persistTeams()
    }

    private fun applyScoreboard(player: Player) {
        val id = teamOf[player.uniqueId] ?: return
        val board = server.scoreboardManager.mainScoreboard
        val team = board.getTeam("uhc_$id") ?: board.registerNewTeam("uhc_$id").also {
            it.prefix(Component.text("[${id + 1}] ", colors[id % colors.size]))
            it.setAllowFriendlyFire(config.getBoolean("friendly-fire", false))
            it.setCanSeeFriendlyInvisibles(true)
        }
        team.setAllowFriendlyFire(config.getBoolean("friendly-fire", false))
        team.addEntry(player.name)
        player.scoreboard = board
    }

    private fun rebuildScoreboard() {
        val board = server.scoreboardManager.mainScoreboard
        (0 until teamsCount()).forEach { id ->
            val team = board.getTeam("uhc_$id") ?: board.registerNewTeam("uhc_$id")
            team.prefix(Component.text("[${id + 1}] ", colors[id % colors.size]))
            team.setAllowFriendlyFire(config.getBoolean("friendly-fire", false))
        }
        server.onlinePlayers.forEach(::applyScoreboard)
    }

    private fun persistTeams() {
        config.set("saved-teams", null)
        teams.forEach { (id, members) -> config.set("saved-teams.$id", members.map(UUID::toString)) }
        saveConfig()
    }

    private fun restoreTeams() {
        teams.clear(); teamOf.clear()
        val section = config.getConfigurationSection("saved-teams") ?: return
        section.getKeys(false).forEach { key ->
            val id = key.toIntOrNull() ?: return@forEach
            section.getStringList(key).forEach { raw ->
                val uuid = runCatching { UUID.fromString(raw) }.getOrNull() ?: return@forEach
                if (ensureTeam(id).size < teamSize()) { ensureTeam(id).add(uuid); teamOf[uuid] = id }
            }
        }
    }

    private fun openTeams(player: Player) {
        val inv = Bukkit.createInventory(UhcHolder("teams"), 54, Component.text("Equipos UHC", NamedTextColor.GOLD))
        for (id in 0 until teamsCount().coerceAtMost(45)) {
            val members = ensureTeam(id).toList()
            val item = ItemStack(if (members.size >= teamSize()) Material.RED_WOOL else Material.LIME_WOOL)
            val meta = item.itemMeta
            meta.displayName(Component.text("Equipo ${id + 1} (${members.size}/${teamSize()})", colors[id % colors.size]))
            meta.lore(members.map { uuid -> Component.text("• ${Bukkit.getOfflinePlayer(uuid).name ?: uuid.toString()}", NamedTextColor.GRAY) })
            meta.persistentDataContainer.set(guiIdKey, PersistentDataType.STRING, "team")
            meta.persistentDataContainer.set(guiIndexKey, PersistentDataType.INTEGER, id)
            item.itemMeta = meta
            inv.setItem(id, item)
        }
        val leave = ItemStack(Material.BARRIER)
        leave.editMeta { it.displayName(Component.text("Salir de mi equipo", NamedTextColor.RED)); it.persistentDataContainer.set(guiIdKey, PersistentDataType.STRING, "leave") }
        inv.setItem(49, leave)
        player.openInventory(inv)
    }

    private fun openScenarioGui(player: Player) {
        val inv = Bukkit.createInventory(UhcHolder("scenarios"), 27, Component.text("Administrar escenarios", NamedTextColor.GOLD))
        Scenario.entries.forEachIndexed { index, scenario ->
            val enabled = scenarios[scenario] == true
            val stack = ItemStack(if (enabled) Material.LIME_CONCRETE else Material.RED_CONCRETE)
            stack.editMeta { meta ->
                meta.displayName(Component.text("${scenario.name}: ${if (enabled) "ACTIVADO" else "DESACTIVADO"}", if (enabled) NamedTextColor.GREEN else NamedTextColor.RED))
                meta.persistentDataContainer.set(guiIdKey, PersistentDataType.STRING, "scenario")
                meta.persistentDataContainer.set(guiIndexKey, PersistentDataType.INTEGER, index)
            }
            inv.setItem(index, stack)
        }
        player.openInventory(inv)
    }

    @EventHandler fun onJoin(event: PlayerJoinEvent) {
        val player = event.player
        applyScoreboard(player)
        if (config.getBoolean("crafts.golden_head", true)) player.discoverRecipe(goldenHeadKey) else player.undiscoverRecipe(goldenHeadKey)
        if (config.getBoolean("crafts.light_apple", true)) player.discoverRecipe(lightAppleKey) else player.undiscoverRecipe(lightAppleKey)
    }

    @EventHandler fun onInventoryClick(event: InventoryClickEvent) {
        val holder = event.inventory.holder as? UhcHolder ?: return
        event.isCancelled = true
        if (event.clickedInventory != event.view.topInventory) return
        val player = event.whoClicked as? Player ?: return
        val meta = event.currentItem?.itemMeta ?: return
        when (meta.persistentDataContainer.get(guiIdKey, PersistentDataType.STRING)) {
            "team" -> {
                val id = meta.persistentDataContainer.get(guiIndexKey, PersistentDataType.INTEGER) ?: return
                if (addToTeam(player, id)) { msg(player, "Te uniste al equipo ${id + 1}."); openTeams(player) }
                else msg(player, "Ese equipo está lleno.", NamedTextColor.RED)
            }
            "leave" -> { removeFromTeam(player); msg(player, "Saliste de tu equipo."); openTeams(player) }
            "scenario" -> {
                if (!player.hasPermission("uhc.admin")) return
                val index = meta.persistentDataContainer.get(guiIndexKey, PersistentDataType.INTEGER) ?: return
                val scenario = Scenario.entries.getOrNull(index) ?: return
                setScenario(scenario, scenarios[scenario] != true)
                openScenarioGui(player)
            }
        }
    }

    @EventHandler fun onInventoryDrag(event: InventoryDragEvent) {
        if (event.view.topInventory.holder is UhcHolder) event.isCancelled = true
    }

    private fun setScenario(scenario: Scenario, enabled: Boolean) {
        scenarios[scenario] = enabled
        config.set("scenarios.${scenario.name}", enabled)
        saveConfig()
        logger.info("Escenario ${scenario.name}: ${if (enabled) "ON" else "OFF"}")
    }

    private fun registerRecipes() {
        Bukkit.removeRecipe(goldenHeadKey); Bukkit.removeRecipe(lightAppleKey)
        if (config.getBoolean("crafts.golden_head", true)) {
            val recipe = ShapedRecipe(goldenHeadKey, goldenHeadItem())
            recipe.shape("GGG", "GPG", "GGG")
            recipe.setIngredient('G', Material.GOLD_INGOT); recipe.setIngredient('P', Material.PLAYER_HEAD)
            Bukkit.addRecipe(recipe)
        }
        if (config.getBoolean("crafts.light_apple", true)) {
            val recipe = ShapedRecipe(lightAppleKey, ItemStack(Material.GOLDEN_APPLE))
            recipe.shape(" G ", "GAG", "   ")
            recipe.setIngredient('G', Material.GOLD_INGOT); recipe.setIngredient('A', Material.APPLE)
            Bukkit.addRecipe(recipe)
        }
        server.onlinePlayers.forEach { player ->
            if (config.getBoolean("crafts.golden_head", true)) player.discoverRecipe(goldenHeadKey) else player.undiscoverRecipe(goldenHeadKey)
            if (config.getBoolean("crafts.light_apple", true)) player.discoverRecipe(lightAppleKey) else player.undiscoverRecipe(lightAppleKey)
        }
    }

    private fun goldenHeadItem(): ItemStack {
        val item = ItemStack(Material.PLAYER_HEAD)
        item.editMeta { meta ->
            meta.displayName(Component.text("Cabeza dorada", NamedTextColor.GOLD))
            meta.lore(listOf(Component.text("Consumir: Regeneración II y Absorción", NamedTextColor.YELLOW)))
            meta.persistentDataContainer.set(goldenHeadKey, PersistentDataType.BYTE, 1)
        }
        return item
    }

    @EventHandler fun onConsume(event: PlayerItemConsumeEvent) {
        val meta = event.item.itemMeta ?: return
        if (meta.persistentDataContainer.has(goldenHeadKey, PersistentDataType.BYTE)) {
            event.player.addPotionEffect(PotionEffect(PotionEffectType.REGENERATION, 200, 1, true, true))
            event.player.addPotionEffect(PotionEffect(PotionEffectType.ABSORPTION, 2400, 0, true, true))
        }
    }

    @EventHandler fun onBreak(event: BlockBreakEvent) {
        val player = event.player
        if (scenarios[Scenario.HASTEY_BOYS] == true) player.addPotionEffect(PotionEffect(PotionEffectType.HASTE, 20 * 60, 0, true, false))
        if (scenarios[Scenario.TIMBER] == true && event.block.type.name.endsWith("LOG")) {
            val queue = ArrayDeque<org.bukkit.block.Block>()
            queue.add(event.block)
            val seen = hashSetOf<org.bukkit.block.Block>()
            while (queue.isNotEmpty() && seen.size < 128) {
                val block = queue.removeFirst()
                if (!seen.add(block) || !block.type.name.endsWith("LOG")) continue
                if (block != event.block) block.breakNaturally(player.inventory.itemInMainHand)
                for (face in org.bukkit.block.BlockFace.entries) {
                    val next = block.getRelative(face)
                    if (next.type.name.endsWith("LOG") && next.location.distanceSquared(event.block.location) <= 100) queue.add(next)
                }
            }
        }
        if (scenarios[Scenario.CUT_CLEAN] == true) {
            val drops = when (event.block.type) {
                Material.IRON_ORE, Material.DEEPSLATE_IRON_ORE -> Material.IRON_INGOT
                Material.GOLD_ORE, Material.DEEPSLATE_GOLD_ORE, Material.NETHER_GOLD_ORE -> Material.GOLD_INGOT
                Material.COPPER_ORE, Material.DEEPSLATE_COPPER_ORE -> Material.COPPER_INGOT
                else -> null
            }
            if (drops != null) {
                event.isDropItems = false
                event.block.world.dropItemNaturally(event.block.location, ItemStack(drops, 1))
            }
        }
    }

    @EventHandler fun onDamage(event: EntityDamageEvent) {
        val player = event.entity as? Player ?: return
        if (event.cause == EntityDamageEvent.DamageCause.FALL && scenarios[Scenario.NO_FALL] == true) event.isCancelled = true
        if (event.cause == EntityDamageEvent.DamageCause.FIRE || event.cause == EntityDamageEvent.DamageCause.FIRE_TICK || event.cause == EntityDamageEvent.DamageCause.LAVA) {
            if (scenarios[Scenario.FIRE_LESS] == true) event.damage *= 0.25
        }
    }

    @EventHandler fun onPlayerDeath(event: PlayerDeathEvent) {
        if (scenarios[Scenario.TIME_BOMB] != true) return
        val world = event.entity.world
        val location = event.entity.location.block.location
        val contents = event.drops.map { it.clone() }
        event.drops.clear()
        event.droppedExp = 0
        if (location.block.type != Material.AIR && location.block.type != Material.CAVE_AIR) location.add(0.0, 1.0, 0.0)
        location.block.type = Material.CHEST
        val chest = location.block.state as? org.bukkit.block.Chest
        if (chest != null) {
            contents.forEach { stack -> chest.blockInventory.addItem(stack).values.forEach { leftover -> world.dropItemNaturally(location, leftover) } }
            chest.update(true, false)
        }
        world.spawnParticle(Particle.FLAME, location.clone().add(0.5, 0.8, 0.5), 12, 0.25, 0.25, 0.25, 0.01)
        world.playSound(location, Sound.BLOCK_CHEST_LOCKED, 1f, 0.8f)
        val task = server.scheduler.runTaskLater(this, Runnable {
            val block = location.block
            if (block.type == Material.CHEST) {
                val state = block.state as? org.bukkit.block.Chest
                state?.blockInventory?.contents?.filterNotNull()?.forEach { world.dropItemNaturally(location, it) }
                world.createExplosion(location.clone().add(0.5, 0.5, 0.5), 3.0f, false, false)
                block.type = Material.AIR
            }
            bombTasks.remove(event.entity.uniqueId)
        }, 20L * 30L)
        bombTasks[event.entity.uniqueId] = task
    }

    @EventHandler fun onExplode(event: EntityExplodeEvent) {
        if (scenarios[Scenario.TIME_BOMB] == true) event.blockList().clear()
    }

    private fun startMatch(sender: CommandSender) {
        val worldName = config.getString("arena-world", "world") ?: "world"
        val world = Bukkit.getWorld(worldName)
        if (world == null) { msg(sender, "No existe el mundo '$worldName'.", NamedTextColor.RED); return }
        val online = server.onlinePlayers.toList()
        if (online.isEmpty()) { msg(sender, "No hay jugadores conectados.", NamedTextColor.RED); return }
        if (online.size > maxPlayers()) { msg(sender, "Hay ${online.size} jugadores y la capacidad es ${maxPlayers()}.", NamedTextColor.RED); return }
        val unassigned = online.filter { it.uniqueId !in teamOf }
        for (player in unassigned) {
            val id = freeTeam() ?: break
            addToTeam(player, id)
        }
        val spawnTeams = teams.filterValues { members -> members.any { uuid -> online.any { it.uniqueId == uuid } } }
        spawnTeams.forEachIndexed { index, entry ->
            val angle = 2.0 * Math.PI * index / spawnTeams.size.coerceAtLeast(1)
            val radius = config.getDouble("team-spread-radius", 24.0)
            val x = config.getDouble("arena-center-x", 0.0) + cos(angle) * radius
            val z = config.getDouble("arena-center-z", 0.0) + sin(angle) * radius
            val highest = world.getHighestBlockAt(x.toInt(), z.toInt()).location.add(0.5, 1.0, 0.5)
            entry.value.mapNotNull { Bukkit.getPlayer(it) }.forEach { it.teleport(highest.clone()); it.gameMode = GameMode.SURVIVAL }
        }
        running = true
        server.worlds.forEach { it.setGameRule(GameRule.NATURAL_REGENERATION, false) }
        val border = world.worldBorder
        border.center = Location(world, config.getDouble("arena-center-x", 0.0), 0.0, config.getDouble("arena-center-z", 0.0))
        border.size = config.getDouble("border.start-size", 2000.0)
        border.setSize(config.getDouble("border.end-size", 100.0), config.getLong("border.shrink-seconds", 3600))
        msg(server.console, "¡La partida UHC ha comenzado!")
        server.broadcast(Component.text("¡UHC iniciado! ¡Buena suerte!", NamedTextColor.GREEN))
    }

    private fun stopMatch(sender: CommandSender) {
        running = false; borderTask?.cancel(); borderTask = null
        server.worlds.forEach { world -> world.setGameRule(GameRule.NATURAL_REGENERATION, true); world.worldBorder.setSize( world.worldBorder.size ) }
        msg(sender, "Partida detenida. La regeneración natural fue restaurada.")
    }

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<out String>): Boolean {
        if (command.name.equals("teams", true)) {
            val player = sender as? Player ?: run { msg(sender, "Solo jugadores pueden usar este comando.", NamedTextColor.RED); return true }
            openTeams(player); return true
        }
        if (!sender.hasPermission("uhc.admin")) { msg(sender, "No tienes permiso.", NamedTextColor.RED); return true }
        if (args.isEmpty()) { msg(sender, "Uso: /uhc teamsize|scenario|craft|start|stop|reload", NamedTextColor.YELLOW); return true }
        when (args[0].lowercase()) {
            "teamsize" -> {
                val size = args.getOrNull(1)?.toIntOrNull()
                if (size == null || size < 1) { msg(sender, "Uso: /uhc teamsize <número>", NamedTextColor.RED); return true }
                config.set("team-size", size)
                teams.values.forEach { members -> while (members.size > size) { val uuid = members.last(); members.remove(uuid); teamOf.remove(uuid); Bukkit.getPlayer(uuid)?.let { player -> server.scoreboardManager.mainScoreboard.getTeams().forEach { it.removeEntry(player.name) }; msg(player, "Fuiste retirado del equipo por el nuevo límite.", NamedTextColor.RED) } } }
                saveConfig(); persistTeams(); msg(sender, "Tamaño de equipo actualizado a $size.")
            }
            "scenario" -> {
                when (args.getOrNull(1)?.lowercase()) {
                    "list" -> msg(sender, Scenario.entries.joinToString { "${it.name}=${if (scenarios[it] == true) "ON" else "OFF"}" })
                    "gui" -> { val p = sender as? Player; if (p == null) msg(sender, "Solo jugadores pueden abrir el menú.", NamedTextColor.RED) else openScenarioGui(p) }
                    else -> {
                        val scenario = args.getOrNull(1)?.let { raw -> Scenario.entries.firstOrNull { it.name.equals(raw, true) } }
                        if (scenario == null) msg(sender, "Escenarios: ${Scenario.entries.joinToString()}", NamedTextColor.RED)
                        else { val on = args.getOrNull(2)?.let { it.equals("on", true) } ?: (scenarios[scenario] != true); setScenario(scenario, on); msg(sender, "${scenario.name}: ${if (on) "ON" else "OFF"}.") }
                    }
                }
            }
            "craft" -> {
                val name = args.getOrNull(1)?.lowercase(); val enabled = args.getOrNull(2)?.lowercase()
                if (name !in listOf("golden_head", "light_apple") || enabled !in listOf("on", "off")) { msg(sender, "Uso: /uhc craft <golden_head|light_apple> <on|off>", NamedTextColor.RED); return true }
                config.set("crafts.$name", enabled == "on"); saveConfig(); registerRecipes(); msg(sender, "Crafteo $name ${enabled!!.uppercase()}.")
            }
            "start" -> startMatch(sender)
            "stop" -> stopMatch(sender)
            "reload" -> { reloadConfig(); Scenario.entries.forEach { scenarios[it] = config.getBoolean("scenarios.${it.name}", false) }; rebuildScoreboard(); registerRecipes(); msg(sender, "Configuración recargada.") }
            else -> msg(sender, "Subcomando desconocido.", NamedTextColor.RED)
        }
        return true
    }

    override fun onTabComplete(sender: CommandSender, command: Command, alias: String, args: Array<out String>): List<String> = when (args.size) {
        1 -> listOf("teamsize", "scenario", "craft", "start", "stop", "reload").filter { it.startsWith(args[0], true) }
        2 -> when (args[0].lowercase()) { "scenario" -> listOf("list", "gui").plus(Scenario.entries.map { it.name.lowercase() }).filter { it.startsWith(args[1], true) }; "craft" -> listOf("golden_head", "light_apple").filter { it.startsWith(args[1], true) }; else -> emptyList() }
        3 -> when (args[0].lowercase()) { "craft" -> listOf("on", "off").filter { it.startsWith(args[2], true) }; "scenario" -> listOf("on", "off").filter { it.startsWith(args[2], true) }; else -> emptyList() }
        else -> emptyList()
    }
}

class UhcHolder(val id: String) : InventoryHolder {
    private var inventory: Inventory? = null
    override fun getInventory(): Inventory = inventory ?: Bukkit.createInventory(this, 9).also { inventory = it }
}

