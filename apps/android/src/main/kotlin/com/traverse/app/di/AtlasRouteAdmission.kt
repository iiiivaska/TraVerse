package com.traverse.app.di

import com.traverse.adapters.nativebridge.IndexedGraphState
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.entitlements.QuestAccessDecision
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.quest.OfflineRouteRequest
import com.traverse.storage.StorageRepository
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class AtlasSubmission(
    val request: OfflineRouteRequest,
    private val owner: AtlasRouteAdmission,
) {
    val id: UUID = UUID.randomUUID()
    private enum class Phase { NEW, ACCEPTED, CLAIMED, DECIDED, CHARGED, RELEASED, UNKNOWN }
    private var phase = Phase.NEW
    private var accepted: AtlasOffer? = null
    private var proposal: AtlasPlan? = null
    private val generating = Mutex()

    suspend fun propose(compute: suspend () -> AtlasPlan): AtlasPlan = generating.withLock {
        synchronized(owner) {
            if (!active) return AtlasPlan()
            proposal?.let { return it }
        }
        val result = compute()
        synchronized(owner) {
            if (active) result.also { proposal = it } else AtlasPlan()
        }
    }

    val active get() = owner.owns(this)
    val accounted get() = synchronized(owner) { phase == Phase.CHARGED }
    val granted get() = synchronized(owner) { phase == Phase.CHARGED || phase == Phase.RELEASED }

    fun accept(offer: AtlasOffer) = synchronized(owner) {
        if (!active || proposal?.offer !== offer || offer.submission !== this || phase != Phase.NEW || !offer.current()) return@synchronized false
        accepted = offer
        phase = Phase.ACCEPTED
        true
    }

    fun owns(offer: AtlasOffer) = synchronized(owner) { active && accepted === offer }

    fun claim() = synchronized(owner) {
        if (!active || phase != Phase.ACCEPTED) return@synchronized false
        phase = Phase.CLAIMED
        true
    }

    fun decide(offer: AtlasOffer, valid: () -> Boolean) = synchronized(owner) {
        if (phase != Phase.CLAIMED || !owns(offer) || !valid()) return@synchronized false
        phase = Phase.DECIDED
        true
    }

    // Revocation fences visibility. It cannot change a decision already made by the writer.
    fun settle(charged: Boolean) = synchronized(owner) {
        check(phase == Phase.DECIDED)
        phase = if (charged) Phase.CHARGED else Phase.RELEASED
        accepted = null
        if (charged) owner.record(id, AtlasRouteAdmission.Outcome.UNDELIVERED)
    }

    fun uncertain() = synchronized(owner) {
        if (phase == Phase.DECIDED) {
            phase = Phase.UNKNOWN
            owner.record(id, AtlasRouteAdmission.Outcome.UNKNOWN)
        }
        cancel()
    }

    fun matches(offer: AtlasOffer) = synchronized(owner) { proposal?.offer === offer && granted }
    fun cancel() = owner.revoke(this)
    fun discard() {
        accepted = null
        proposal = null
    }
}

internal class AtlasOffer(
    val submission: AtlasSubmission,
    val account: String?,
    val policy: Set<PrivacyZone>,
    val pack: String,
    val revision: RegionPackRouting.Revision,
    val probe: () -> IndexedGraphState,
    val current: () -> Boolean,
    private val route: AtlasPlan,
    private val awaitGraph: suspend () -> Boolean,
) {
    init { require(route.ready && route.options.isNotEmpty()) }

    fun matches(candidate: AtlasPlan) = candidate === route && current()
    suspend fun revalidate() = route.revalidate()
    suspend fun confirmed(): AtlasPlan? {
        if (!submission.granted || !current() || !awaitGraph()) return null
        return route.takeIf { current() }
    }
}

internal class AtlasRouteAdmission(
    private val storage: StorageRepository,
    private val engine: EntitlementEngine,
) {
    enum class Outcome { UNDELIVERED, UNKNOWN }
    private val outcomes = mutableMapOf<UUID, Outcome>()
    private var closed = false
    private var surface: Any? = null
    private var active: AtlasSubmission? = null
    private val revision = MutableStateFlow(0L)
    val changes = revision.asStateFlow()

    @Synchronized fun attach(token: Any) {
        if (closed || token === surface) return
        active?.let(::revoke)
        surface = token
    }

    @Synchronized fun submit(token: Any, request: OfflineRouteRequest): AtlasSubmission {
        if (closed || token !== surface) return AtlasSubmission(request, this)
        active?.let(::revoke)
        return AtlasSubmission(request, this).also { active = it }
    }

    @Synchronized fun owns(input: AtlasSubmission) = active === input

    @Synchronized fun revoke(input: AtlasSubmission) {
        if (active !== input) return
        active = null
        input.discard()
        revision.value++
    }

    @Synchronized fun cancel(token: Any) {
        if (token === surface) active?.let(::revoke)
    }

    @Synchronized fun detach(token: Any) {
        if (token !== surface) return
        active?.let(::revoke)
        surface = null
    }

    @Synchronized fun close() {
        closed = true
        active?.let(::revoke)
        surface = null
    }

    @Synchronized fun record(id: UUID, outcome: Outcome) { outcomes[id] = outcome }
    @Synchronized fun pending(id: UUID) = outcomes[id]

    // Only the synchronous state assignment and receipt acknowledgement run in this transition.
    @Synchronized fun publish(
        token: Any,
        input: AtlasSubmission,
        offer: AtlasOffer,
        route: AtlasPlan,
        assign: () -> Boolean,
    ): Boolean {
        if (closed || token !== surface || active !== input || !input.matches(offer) || !offer.matches(route)) return false
        if (input.accounted && outcomes[input.id] != Outcome.UNDELIVERED) return false
        if (!assign() || active !== input || !offer.current()) return false
        if (input.accounted) outcomes.remove(input.id)
        return true
    }

    suspend fun confirm(
        submission: AtlasSubmission,
        id: UUID,
        offer: AtlasOffer,
        owner: RouteQuotaCommit,
    ): AtlasPlan = withContext(Dispatchers.IO) {
        val stale = AtlasPlan(notice = "Данные изменились. Постройте маршрут заново.")
        val denied = AtlasPlan(notice = "Проверьте домашний регион и лимит квестов.")
        if (!submission.owns(offer) || id != submission.id || !offer.current() ||
            !offer.revalidate()
        ) return@withContext stale
        val context = currentCoroutineContext()
        var limited = false
        try {
            val current = owner.commitQuotaIfCurrent(offer.revision, offer.probe) {
                var charge = false
                var claimed = false
                storage.editRouteQuota(offer.policy) { fresh, persisted ->
                    context.ensureActive()
                    if (persisted.activeAccountId != offer.account || !offer.current()) return@editRouteQuota fresh
                    val access = engine.reconcile(persisted, null, false).accessState
                    val gate = engine.canGenerateQuest(access, fresh, offer.pack, false)
                    if (gate !is QuestAccessDecision.Allowed) {
                        limited = true
                        return@editRouteQuota fresh
                    }
                    if (!submission.claim()) return@editRouteQuota fresh
                    if (!submission.decide(offer) { context.isActive && offer.current() }) return@editRouteQuota fresh
                    claimed = true
                    charge = gate.consumesMonthlyQuota
                    if (charge) engine.recordQuestGenerationResult(fresh, false, true) else fresh
                }
                if (claimed) submission.settle(charge)
            }
            when {
                !current || !offer.current() -> stale
                limited -> denied
                else -> offer.confirmed() ?: stale
            }
        } catch (cancelled: CancellationException) {
            submission.uncertain()
            throw cancelled
        } catch (_: Exception) {
            submission.uncertain()
            AtlasPlan(notice = "Не удалось проверить карту или настройки приватности.")
        }
    }
}
