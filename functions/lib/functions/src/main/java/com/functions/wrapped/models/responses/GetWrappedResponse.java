package com.functions.wrapped.models.responses;

import java.util.List;

import com.functions.wrapped.models.SportshubWrappedData;
import com.functions.wrapped.models.SportshubWrappedData.DateRange;
import com.functions.wrapped.models.SportshubWrappedData.MostPopularEvent;
import com.functions.wrapped.models.SportshubWrappedData.SportBreakdown;

public record GetWrappedResponse<T>(T sportshubWrappedData) {
    // Only explicitly shared fields belong in the public response, including nested events.
    public record SharedEvent(String eventId, String eventImage, String name, int attendance) {
        static SharedEvent from(MostPopularEvent event) {
            return event == null ? null : new SharedEvent(
                    event.getEventId(), event.getEventImage(), event.getName(), event.getAttendance());
        }
    }

    public record SharedWrapped(
            String organiserName, int year, DateRange dateRange, int eventsCreated, int ticketsSold,
            int totalEventViews, SharedEvent mostPopularEvent, Integer uniqueAttendees,
            Integer repeatAttendeeRate, Integer soldOutEvents, Integer totalHoursHosted,
            String busiestMonth, Integer busiestMonthEvents, List<SportBreakdown> sportsBreakdown,
            List<SharedEvent> topEvents) {}

    public static GetWrappedResponse<SharedWrapped> forSharing(SportshubWrappedData data) {
        List<SharedEvent> events = data.getTopEvents() == null ? List.of()
                : data.getTopEvents().stream().map(SharedEvent::from).toList();
        return new GetWrappedResponse<>(new SharedWrapped(
                data.getOrganiserName(), data.getYear(), data.getDateRange(), data.getEventsCreated(),
                data.getTicketsSold(), data.getTotalEventViews(), SharedEvent.from(data.getMostPopularEvent()),
                data.getUniqueAttendees(), data.getRepeatAttendeeRate(), data.getSoldOutEvents(),
                data.getTotalHoursHosted(), data.getBusiestMonth(), data.getBusiestMonthEvents(),
                data.getSportsBreakdown(), events));
    }
}
