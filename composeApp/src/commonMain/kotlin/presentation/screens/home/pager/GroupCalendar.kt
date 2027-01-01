package io.github.vrcmteam.vrcm.presentation.screens.home.pager

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.vrcmteam.vrcm.presentation.compoments.AImage
import io.github.vrcmteam.vrcm.presentation.designsystem.*
import io.github.vrcmteam.vrcm.presentation.settings.locale.LocaleStrings
import io.github.vrcmteam.vrcm.presentation.settings.locale.strings
import io.github.vrcmteam.vrcm.presentation.supports.AppIcons
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.format
import kotlinx.datetime.format.char
import kotlinx.datetime.number
import kotlinx.datetime.plus

/** 月视图和整月列表共用首页的滚动容器，切换视图保留当前月份和选中日期。 */
internal fun LazyListScope.groupCalendarItems(
    state: GroupCalendarState,
    listView: Boolean,
    onListViewChange: (Boolean) -> Unit,
    onMonthChange: (LocalDate, LocalDate?) -> Unit,
    onRetry: () -> Unit,
    onOpenEvent: (String) -> Unit,
) {
    val inset = Modifier.fillMaxWidth().padding(horizontal = AppSpacing.page)
    item(key = "group-calendar") {
        Column(inset, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppText(strings.groupCalendar, Modifier.weight(1f), style = AppTheme.type.title2)
                // 两个图标段各占一个触控目标，标题可随字号换行。
                AppSegmentedControl(
                    count = 2,
                    selectedIndex = if (listView) 1 else 0,
                    onSelect = { onListViewChange(it == 1) },
                    modifier = Modifier.width(AppSize.touchTarget * 2),
                ) { index ->
                    if (index == 0) AppIcon(AppIcons.DateRange, strings.calendarMonthView, Modifier.size(20.dp))
                    else AppIcon(AppIcons.Menu, strings.calendarListView, Modifier.size(20.dp))
                }
            }
            val calendar = @Composable {
                MonthCalendar(state, listView, onMonthChange) { today ->
                    onMonthChange(today.monthStart, today)
                    onListViewChange(false)
                }
            }
            val agenda = @Composable {
                DayAgenda(state, listView, onRetry, onOpenEvent)
            }
            BoxWithConstraints {
                // 月历需容纳七列触控目标，右栏至少留出一张活动卡片的宽度。
                if (!listView && maxWidth >= 720.dp && LocalDensity.current.fontScale <= 1.4f) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Box(Modifier.weight(0.46f)) { calendar() }
                        Box(Modifier.weight(0.54f)) { agenda() }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        calendar()
                        if (!listView || state.events.isEmpty() || state.failed || state.isLoading) agenda()
                    }
                }
            }
        }
    }
    if (listView) {
        state.events.forEach { (day, events) ->
            item(key = "group-events-$day") { DayHeader(day, events.size, inset) }
            items(events, key = { "group-event-${it.event.id}-${it.event.startsAt}" }) {
                GroupEventCard(it, onOpenEvent, inset)
            }
        }
    }
}

@Composable
private fun MonthCalendar(
    state: GroupCalendarState,
    listView: Boolean,
    onMonthChange: (LocalDate, LocalDate?) -> Unit,
    onToday: (LocalDate) -> Unit,
) {
    val month = state.month
    val labels = strings
    AppSurface(shape = AppShapes.l) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                AppText(
                    labels.calendarMonthTitle.replace("%year%", month.year.toString())
                        .replace("%month%", month.month.number.toString()),
                    Modifier.align(Alignment.CenterVertically).padding(horizontal = 4.dp),
                    style = AppTheme.type.headline,
                )
                // 空间不足时按钮组整行换行，年份和月份始终在一起。
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppButton(
                        text = labels.calendarToday,
                        onClick = { onToday(localToday()) },
                        style = AppButtonStyle.Tinted,
                        size = AppButtonSize.Small,
                    )
                    AppIconButton(onClick = { onMonthChange(month.plus(-1, DateTimeUnit.MONTH), null) }) {
                        AppIcon(AppIcons.KeyboardArrowLeft, labels.calendarPreviousMonth, tint = AppTheme.colors.tint)
                    }
                    AppIconButton(onClick = { onMonthChange(month.plus(1, DateTimeUnit.MONTH), null) }) {
                        AppIcon(AppIcons.KeyboardArrowLeft, labels.calendarNextMonth, Modifier.rotate(180f), AppTheme.colors.tint)
                    }
                }
            }
            if (!listView) {
                Row(Modifier.fillMaxWidth()) {
                    labels.calendarWeekdays.forEach {
                        AppText(
                            it, Modifier.weight(1f), style = AppTheme.type.footnoteEmphasized,
                            color = AppTheme.colors.secondaryLabel, textAlign = TextAlign.Center,
                        )
                    }
                }
                val first = month.plus(-month.dayOfWeek.ordinal, DateTimeUnit.DAY)
                val nextMonth = month.plus(1, DateTimeUnit.MONTH)
                Column {
                    var monday = first
                    while (monday < nextMonth) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            repeat(7) { column ->
                                val date = monday.plus(column, DateTimeUnit.DAY)
                                CalendarDay(
                                    date, state, Modifier.weight(1f),
                                    onClick = { onMonthChange(date.monthStart, date) },
                                )
                            }
                        }
                        monday = monday.plus(7, DateTimeUnit.DAY)
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarDay(date: LocalDate, state: GroupCalendarState, modifier: Modifier, onClick: () -> Unit) {
    val selected = date == state.selectedDay
    val count = state.events[date].orEmpty().size
    val colors = AppTheme.colors
    val label = strings.dayTitle(date) + ", " + strings.eventCount(count)
    val textColor = when {
        selected -> colors.onTint
        date == state.today -> colors.tint
        date.month != state.month.month -> colors.tertiaryLabel
        else -> colors.label
    }
    Box(
        modifier.clip(AppShapes.s)
            .selectable(selected = selected, onClick = onClick, role = Role.Button)
            .semantics { contentDescription = label }
            .heightIn(min = AppSize.touchTarget),
        contentAlignment = Alignment.Center,
    ) {
        val highlight = when {
            selected -> Modifier.background(colors.tint, AppShapes.m)
            date == state.today -> Modifier.background(colors.tintSoft, AppShapes.m)
            else -> Modifier
        }
        Column(
            Modifier.sizeIn(minWidth = AppSize.iconButton, minHeight = AppSize.iconButton)
                .then(highlight).padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
        ) {
            AppText(
                date.day.toString(), color = textColor, textAlign = TextAlign.Center,
                style = if (selected || date == state.today) AppTheme.type.calloutEmphasized else AppTheme.type.callout,
            )
            // 最多三个点，预留相同高度让无活动日期的数字也对齐。
            Row(Modifier.height(4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                repeat(count.coerceAtMost(3)) {
                    Spacer(Modifier.size(4.dp).background(if (selected) colors.onTint else colors.tint, AppShapes.capsule))
                }
            }
        }
    }
}

@Composable
private fun DayAgenda(
    state: GroupCalendarState,
    listView: Boolean,
    onRetry: () -> Unit,
    onOpenEvent: (String) -> Unit,
) {
    val day = state.selectedDay
    val events = state.events[day].orEmpty()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            state.isLoading -> AppActivityIndicator(Modifier.align(Alignment.CenterHorizontally))
            state.failed -> Row(
                Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            ) {
                AppText(strings.calendarFailed, Modifier.weight(1f), color = AppTheme.colors.secondaryLabel)
                AppButton(strings.retry, onClick = onRetry, style = AppButtonStyle.Plain)
            }
            state.events.isEmpty() || (!listView && events.isEmpty()) -> {
                AppText(
                    if (state.events.isEmpty()) strings.calendarNoEvents else strings.calendarDayEmpty,
                    Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    color = AppTheme.colors.secondaryLabel,
                    style = AppTheme.type.subheadline,
                    textAlign = TextAlign.Center,
                )
            }
        }
        if (!listView && events.isNotEmpty()) {
            DayHeader(day, events.size)
            events.forEach { GroupEventCard(it, onOpenEvent) }
        }
    }
}

@Composable
private fun DayHeader(day: LocalDate, count: Int, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        AppText(strings.dayTitle(day), Modifier.weight(1f), style = AppTheme.type.headline)
        AppText(strings.eventCount(count), style = AppTheme.type.footnote, color = AppTheme.colors.secondaryLabel)
    }
}

private fun LocaleStrings.eventCount(count: Int) = calendarEventCount.replace("%d", count.toString())

private fun LocaleStrings.dayTitle(day: LocalDate) = calendarDayTitle
    .replace("%month%", day.month.number.toString())
    .replace("%day%", day.day.toString())
    .replace("%weekday%", calendarWeekdays[day.dayOfWeek.ordinal])

private val EventTime = LocalTime.Format { hour(); char(':'); minute() }

@Composable
private fun GroupEventCard(item: GroupEventVo, onOpenEvent: (String) -> Unit, modifier: Modifier = Modifier) {
    val event = item.event
    var expanded by rememberSaveable(event.id, event.startsAt) { mutableStateOf(false) }
    val image = event.imageUrl?.takeIf { it.isNotBlank() } ?: event.ownerIconUrl
    val description = event.description.orEmpty().trim()
    val canOpen = !event.ownerId.isNullOrBlank()
    val expandable = canOpen || description.isNotEmpty()
    AppSurface(
        modifier = modifier.fillMaxWidth(),
        shape = AppShapes.l,
        onClick = { expanded = !expanded },
        enabled = expandable,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!image.isNullOrBlank()) {
                    // 封面占内容宽度的约三分之一，宽屏按 460dp 的卡片计算上限，大字号优先留给文字。
                    AImage(
                        modifier = Modifier.widthIn(max = 460.dp)
                            .fillMaxWidth(if (LocalDensity.current.fontScale > 1.3f) 0.22f else 0.32f)
                            .aspectRatio(1.5f).clip(AppShapes.m),
                        imageData = image,
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val endDate = when (item.end.date) {
                            item.start.date -> ""
                            item.start.date.plus(1, DateTimeUnit.DAY) -> "${strings.calendarNextDay} "
                            else -> "${item.end.month.number}/${item.end.day} "
                        }
                        AppText(
                            "${item.start.time.format(EventTime)} – $endDate${item.end.time.format(EventTime)}",
                            Modifier.align(Alignment.CenterVertically),
                            style = AppTheme.type.footnoteEmphasized,
                            color = AppTheme.colors.tint,
                        )
                        when (event.accessType) {
                            "public" -> AppCapsule(strings.friendActivityAccessPublic, tone = AppCapsuleTone.Tint)
                            "group" -> AppCapsule(strings.createInstanceGroupMembers)
                        }
                    }
                    AppText(
                        event.title, style = AppTheme.type.headline,
                        maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
                    )
                    if (item.groupName.isNotEmpty()) AppText(
                        item.groupName, style = AppTheme.type.footnote, color = AppTheme.colors.secondaryLabel,
                        maxLines = if (expanded) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (expandable) AppIcon(
                    if (expanded) AppIcons.ExpandLess else AppIcons.ExpandMore,
                    contentDescription = null, modifier = Modifier.size(18.dp), tint = AppTheme.colors.secondaryLabel,
                )
            }
            if (expanded) {
                AppDivider()
                if (description.isNotEmpty()) AppText(description, style = AppTheme.type.subheadline)
                if (canOpen) AppButton(
                    text = strings.calendarOpenEvent,
                    icon = AppIcons.OpenInNew,
                    style = AppButtonStyle.Tinted,
                    onClick = { onOpenEvent("https://vrchat.com/home/group/${event.ownerId}/calendar/${event.id}") },
                )
            }
        }
    }
}
