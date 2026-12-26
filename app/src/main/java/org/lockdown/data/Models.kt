package org.lockdown.data

import kotlinx.serialization.Serializable
import org.lockdown.core.policy.*
import org.lockdown.core.schedule.*

@Serializable
data class Options(
    val delay: Int = 24,
    val weekly: Int = 2,
    val passMinutes: Int = 5,
    val refill: Int = 1,
    val boundary: Int = 240,
    val budgets: Map<String, Int> = emptyMap(),
    val domains: Map<String, Set<String>> = emptyMap(),
    val digest: Boolean = true,
    val dnd: Boolean = false,
    val summary: Boolean = false,
    val savedMinutes: Int = 3,
    val lines: List<String> = listOf("Give your attention to what matters."),
    val quick: Int = 25,
    val appGate: Boolean = false,
    val friend: String = "",
    val contact: String = "",
    val protect: Boolean = true,
    val restrictions: Set<String> = emptySet(),
    val hide: Boolean = false
) {
    init {
        require(delay in 1..168 && weekly in 0..100 && passMinutes in 1..60 && refill in 1..7)
        require(boundary in 0..1439 && quick in 1..1440 && savedMinutes in 1..120)
        require(lines.isNotEmpty() && lines.all { it.isNotBlank() })
        require(budgets.values.all { it in 1..1440 })
        require(domains.values.flatten().all { it.matches(Regex("[a-z0-9.-]+[.][a-z]{2,}")) })
        require(contact.isEmpty() || contact.matches(Regex("[+]?[0-9]{7,15}")))
    }

    fun weaker(old: Options) = delay < old.delay || weekly > old.weekly || passMinutes > old.passMinutes ||
        refill != old.refill || boundary != old.boundary || (!dnd && old.dnd) || (!protect && old.protect) ||
        (!hide && old.hide) || !restrictions.containsAll(old.restrictions) ||
        (old.friend.isNotEmpty() && old.friend != friend) || (!appGate && old.appGate) ||
        (old.contact.isNotEmpty() && old.contact != contact) ||
        budgets.any { it.value > (old.budgets[it.key] ?: 0) } ||
        domains.any { !(old.domains[it.key].orEmpty().containsAll(it.value)) }
}

@Serializable
data class Config(
    val rules: List<Rule> = emptyList(),
    val profiles: Map<String, Profile> = mapOf("Default" to Profile(false)),
    val options: Options = Options()
) {
    init {
        require("Default" in profiles && profiles.keys.all { it.isNotBlank() })
        require(rules.all { it.profile in profiles && !it.id.startsWith("focus:") })
        require(rules.distinctBy { it.id }.size == rules.size)
    }

    fun delayed(old: Config) = options.weaker(old.options) ||
        profiles.any { (name, p) -> p.level < (old.profiles[name]?.level ?: Level.Relaxed) } ||
        rules.any { new -> old.rules.any { it.id == new.id && (it.level > new.level || it.waitMinutes > new.waitMinutes) } }

    fun tighter(old: Config, defaultBlocks: Set<String> = BlockPolicy.commonBlocks): Boolean {
        if (delayed(old)) return false
        if (old.rules.any { prev -> rules.none { it.id == prev.id && Friction.tighter(prev, it) } }) return false
        val changed = (profiles.values + old.profiles.values).flatMap { it.overrides.keys }.toSet()
        return old.profiles.keys.all { name ->
            name in profiles && changed.none {
                BlockPolicy.allowed(it, name, profiles, defaultBlocks) && !BlockPolicy.allowed(it, name, old.profiles, defaultBlocks)
            }
        }
    }
}

@Serializable
data class Pending(val config: Config, val requested: Long, val hours: Int)

@Serializable
data class Snapshot(
    val config: Config = Config(),
    val onboard: Boolean = false,
    val seeded: Boolean = false,
    val pending: Pending? = null,
    val sessions: List<Session> = emptyList(),
    val passes: List<Pass> = emptyList(),
    val wakes: Map<String, Long> = emptyMap(),
    val peekDay: String = "",
    val used: Map<String, Long> = emptyMap(),
    val peeking: Set<String> = emptySet(),
    val anchor: Anchor? = null,
    val anchorZone: String? = null,
    val activeSince: Long? = null,
    val tracked: Map<String, Long> = emptyMap(),
    val interrupted: Set<String> = emptySet(),
    val removal: Long? = null,
    val deadlineClock: Anchor? = null,
    val cooldown: Long? = null,
    val suspended: Set<String> = emptySet(),
    val hidden: Set<String> = emptySet(),
    val hiddenInstalls: Map<String, Long> = emptyMap(),
    val applied: Set<String> = emptySet(),
    val oldFilter: Int? = null,
    val oldPolicy: List<Int> = emptyList(),
    val lastSummary: Long = 0,
    val lastReminder: Long = 0,
    val missing: Boolean = false,
    val autoStart: Boolean = false
) {
    // The foreground set is constant between window events. Charge once at the next edge.
    fun peekDurations(elapsed: Long, boot: Int): Map<String, Long> {
        val start = anchor ?: return emptyMap()
        if (start.boot != boot || elapsed <= start.elapsed || peeking.isEmpty()) return emptyMap()
        return peeking.associateWith { pkg ->
            val left = (config.options.budgets[pkg] ?: 0) * MIN - (used[pkg] ?: 0L)
            minOf(left, elapsed - start.elapsed, start.until - start.wall)
        }.filterValues { it > 0 }
    }

    fun request(new: Config, now: Long, active: Boolean): Snapshot {
        if (new.delayed(config)) {
            require(!active)
            return copy(pending = Pending(new, now, config.options.delay))
        }
        return copy(config = new, pending = null, cooldown = null)
    }

    // Keep slow exits and cooling periods on elapsed time even when no schedule is active.
    fun alignDeadlines(now: Long, elapsed: Long, boot: Int): Snapshot {
        val prior = deadlineClock
        if (prior == null || prior.boot != boot || elapsed < prior.elapsed) return this
        val shift = now - prior.wall - (elapsed - prior.elapsed)
        if (kotlin.math.abs(shift) <= 2000) return this
        return copy(
            pending = pending?.copy(requested = pending.requested + shift),
            removal = removal?.plus(shift),
            cooldown = cooldown?.plus(shift),
            lastReminder = if (lastReminder == 0L) 0 else lastReminder + shift
        )
    }

    fun applyPending(now: Long, active: Boolean): Snapshot {
        val p = pending ?: return this
        return if (BlockPolicy.ready(now, p.requested, p.hours, active)) {
            copy(config = p.config, pending = null)
        } else {
            this
        }
    }
}
