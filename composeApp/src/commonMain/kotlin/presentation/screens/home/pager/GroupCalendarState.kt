@file:OptIn(kotlin.time.ExperimentalTime::class)

package io.github.vrcmteam.vrcm.presentation.screens.home.pager

import io.github.vrcmteam.vrcm.network.api.groups.data.GroupCalendarEvent
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.todayIn
import kotlin.time.Clock
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Instant

internal fun localToday(): LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault())

internal val LocalDate.monthStart: LocalDate get() = LocalDate(year, month, 1)

/** month 是本地月份的第一天。用户还没选日期时，优先展示今天或下一个有活动的日期。 */
internal data class GroupCalendarState(
    val today: LocalDate = localToday(),
    val month: LocalDate = today.monthStart,
    val selection: LocalDate? = null,
    val events: Map<LocalDate, List<GroupEventVo>> = emptyMap(),
    val isLoading: Boolean = false,
    val failed: Boolean = false,
) {
    val selectedDay: LocalDate = selection ?: events.keys.firstOrNull { it >= today }
        ?: if (month == today.monthStart) today else events.keys.lastOrNull() ?: month
}

internal data class GroupEventVo(
    val event: GroupCalendarEvent,
    val groupName: String,
    val start: LocalDateTime,
    val end: LocalDateTime,
)

/** 本地月初和月末可能落在不同的 UTC 月，按半开区间取交集，避免漏掉跨月的场次。 */
internal fun LocalDate.calendarQueryMonths(zone: TimeZone): List<LocalDate> {
    val start = atStartOfDayIn(zone)
    val end = plus(1, DateTimeUnit.MONTH).atStartOfDayIn(zone)
    return listOf(
        start.toLocalDateTime(TimeZone.UTC).date.monthStart,
        this,
        (end - 1.nanoseconds).toLocalDateTime(TimeZone.UTC).date.monthStart,
    ).distinct()
}

/** 按实际开始时刻排序，再按本地日期分组。夏令时结束时，本地钟面时间可能会倒退。 */
internal fun List<GroupCalendarEvent>.eventsByDay(
    month: LocalDate,
    zone: TimeZone,
    groupNames: Map<String, String>,
): Map<LocalDate, List<GroupEventVo>> = asSequence()
    .filter { it.isDraft != true && it.deletedAt == null && it.id.isNotBlank() && it.title.isNotBlank() }
    .mapNotNull { event ->
        val start = Instant.parseOrNull(event.startsAt) ?: return@mapNotNull null
        val end = Instant.parseOrNull(event.endsAt) ?: return@mapNotNull null
        val localStart = start.toLocalDateTime(zone)
        if (end <= start || localStart.date.monthStart != month) return@mapNotNull null
        val name = event.ownerName?.takeIf { it.isNotBlank() }
            ?: groupNames[event.ownerId] ?: event.ownerId.orEmpty()
        start to GroupEventVo(event, name, localStart, end.toLocalDateTime(zone))
    }
    .distinctBy { (start, item) -> item.event.id to start }
    .sortedBy { it.first }
    .map { it.second }
    .groupBy { it.start.date }
