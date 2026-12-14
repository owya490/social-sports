package com.functions.wrapped.services;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Month;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.events.models.EventData;
import com.functions.events.models.EventMetadata;
import com.functions.events.models.EventTicketType;
import com.functions.events.repositories.EventsRepository;
import com.functions.tickets.models.Order;
import com.functions.tickets.models.Ticket;
import com.functions.tickets.services.TicketsService;
import com.functions.users.models.UserData;
import com.functions.users.services.Users;
import com.functions.utils.TimeUtils;
import com.functions.wrapped.models.SportshubWrappedData;
import com.functions.wrapped.models.SportshubWrappedData.DateRange;
import com.functions.wrapped.models.SportshubWrappedData.MostPopularEvent;
import com.functions.wrapped.models.SportshubWrappedData.SportBreakdown;
import com.functions.wrapped.models.SportshubWrappedData.TopAttendee;
import com.functions.wrapped.repositories.WrappedRepository;
import com.google.cloud.Timestamp;

/**
 * Service for generating and managing Sportshub Wrapped data.
 * Contains methods to calculate various metrics for an organiser's year in
 * review.
 */
public class WrappedService {
    private static final Logger logger = LoggerFactory.getLogger(WrappedService.class);

    // Sydney timezone for all date calculations
    private static final ZoneId SYDNEY_TIMEZONE = ZoneId.of("Australia/Sydney");

    // Years before 2026 are frozen: cached documents stay readable, but new generation is blocked.
    static final int MIN_GENERATABLE_WRAPPED_YEAR = 2026;

    static boolean isYearGeneratable(int year) {
        return year >= MIN_GENERATABLE_WRAPPED_YEAR;
    }

    // Average time in minutes to verify a bank transfer booking
    private static final int AVG_MINUTES_PER_BANK_TRANSFER_VERIFICATION = 5;

    // Eventbrite fees: 5.35% + $1.19 per ticket
    private static final double EVENTBRITE_FEE_PERCENTAGE = 0.0535;
    private static final long EVENTBRITE_FEE_PER_TICKET_CENTS = 119L;

    // Sportshub fees: Stripe (1.65% + $0.30) + Sportshub (1.0% of sales)
    private static final double STRIPE_FEE_PERCENTAGE = 0.0165;
    private static final long STRIPE_FEE_PER_TICKET_CENTS = 30L;
    private static final double SPORTSHUB_FEE_PERCENTAGE = 0.01;

    /**
     * Gets or generates wrapped data for an organiser.
     * First checks if cached data exists, otherwise generates fresh data.
     * 
     * If wrappedId is provided (non-null and non-empty), it will be verified against
     * the stored data. This is used for public share links. If verification fails,
     * an exception is thrown.
     *
     * @param organiserId The organiser's user ID
     * @param year        The year for the wrapped data
     * @param wrappedId   Optional wrappedId for verification (null or empty to skip verification)
     * @return The wrapped data
     */
    public static SportshubWrappedData getOrGenerateWrappedData(String organiserId, int year, String wrappedId) throws Exception {
        logger.info("Getting or generating wrapped data for organiserId: {}, year: {}, wrappedId: {}", 
                organiserId, year, wrappedId);

        // Validate input
        if (organiserId == null || organiserId.isEmpty()) {
            throw new IllegalArgumentException("organiserId cannot be null or empty");
        }
        if (!isYearGeneratable(year)) {
            logger.warn("Blocked generating wrapped data for frozen year: {}, organiserId: {}", year, organiserId);
            throw new IllegalStateException("Generating wrapped data for year " + year + " is disabled");
        }
        if (year < 2020 || year > LocalDate.now(SYDNEY_TIMEZONE).getYear()) {
            throw new IllegalArgumentException("Invalid year: " + year);
        }

        boolean requiresVerification = wrappedId != null && !wrappedId.isEmpty();

        // Check if we have cached wrapped data
        Optional<SportshubWrappedData> cachedData = WrappedRepository.getWrappedData(organiserId, year);
        
        if (cachedData.isPresent()) {
            SportshubWrappedData data = cachedData.get();
            
            // If wrappedId is provided, verify it matches
            if (requiresVerification) {
                if (!wrappedId.equals(data.getWrappedId())) {
                    logger.warn("wrappedId mismatch for organiserId: {}, year: {}. Expected: {}, Got: {}", 
                            organiserId, year, data.getWrappedId(), wrappedId);
                    throw new RuntimeException("Invalid share link - wrappedId does not match");
                }
                logger.info("wrappedId verified successfully for organiserId: {}, year: {}", organiserId, year);
            }
            
            logger.info("Found cached wrapped data for organiserId: {}, year: {}", organiserId, year);
            return data;
        }

        // If verification is required but no data exists, that's an error
        if (requiresVerification) {
            logger.warn("No wrapped data found for organiserId: {}, year: {} but wrappedId verification was required", 
                    organiserId, year);
            throw new RuntimeException("Wrapped data not found for this organiser");
        }

        // Block generating new wrapped documents for frozen years (2025 and earlier)
        if (!isYearGeneratable(year)) {
            logger.warn("Blocked generating new wrapped data for frozen year: {}, organiserId: {}", year, organiserId);
            throw new IllegalStateException("Generating wrapped data for year " + year + " is disabled");
        }

        // Generate fresh wrapped data (only when no verification is required)
        logger.info("Generating fresh wrapped data for organiserId: {}, year: {}", organiserId, year);
        return generateWrappedData(organiserId, year);
    }

    /**
     * Generates fresh wrapped data for an organiser by calculating all metrics.
     *
     * @param organiserId The organiser's user ID
     * @param year        The year for the wrapped data
     * @return The generated wrapped data
     */
    public static SportshubWrappedData generateWrappedData(String organiserId, int year) throws Exception {
        logger.info("Generating wrapped data for organiserId: {}, year: {}", organiserId, year);

        // Validate input
        if (organiserId == null || organiserId.isEmpty()) {
            throw new IllegalArgumentException("organiserId cannot be null or empty");
        }
        if (!isYearGeneratable(year)) {
            logger.warn("Blocked generating wrapped data for frozen year: {}, organiserId: {}", year, organiserId);
            throw new IllegalStateException("Generating wrapped data for year " + year + " is disabled");
        }

        String wrappedId = UUID.randomUUID().toString();

        UserData userData = Users.getUserDataById(organiserId);
        if (userData == null) {
            logger.error("User not found for organiserId: {}", organiserId);
            throw new RuntimeException("User not found for organiserId: " + organiserId);
        }

        // Get organiser name
        String organiserName = getOrganiserName(userData);

        // Calculate date range for the year (using Sydney timezone)
        DateRange dateRange = calculateDateRange(year);

        // Get organiser events with null safety
        List<String> organiserEventIds = userData.getOrganiserEvents();
        if (organiserEventIds == null) {
            organiserEventIds = Collections.emptyList();
        }

        List<EventData> eventData = getAllOrganiserEventsInDateRange(organiserEventIds, dateRange);

        Map<String, EventMetadata> eventMetadataMap = getAllOrganiserEventMetadataForEventsInDateRange(eventData);

        // Build the eventOrderTicketMap: Map<EventId, Map<Order, List<Ticket>>>
        Map<String, Map<Order, List<Ticket>>> eventOrderTicketMap = buildEventOrderTicketMap(eventData, eventMetadataMap);

        // Calculate all metrics
        int eventsCreated = calculateEventsCreated(eventData);
        int ticketsSold = calculateTicketsSold(eventOrderTicketMap);
        long totalSales = calculateTotalSales(eventOrderTicketMap);
        int totalEventViews = calculateTotalEventViews(eventData);
        List<TopAttendee> topRegularAttendees = calculateTopRegularAttendees(eventOrderTicketMap);
        List<MostPopularEvent> topEvents = calculateTopEventsByRevenue(eventData, eventOrderTicketMap);
        MostPopularEvent mostPopularEvent = topEvents.isEmpty()
                ? new MostPopularEvent("", "", "", 0, 0L)
                : topEvents.get(0);
        int minutesSavedBookkeeping = calculateMinutesSavedBookkeeping(ticketsSold);
        long feesSavedVsEventbrite = calculateFeesSavedVsEventbrite(totalSales, ticketsSold);

        AttendeeRetention attendeeRetention = calculateAttendeeRetention(eventOrderTicketMap);
        int soldOutEvents = calculateSoldOutEvents(eventData);
        int totalHoursHosted = calculateTotalHoursHosted(eventData);
        BusiestMonth busiestMonth = calculateBusiestMonth(eventData);
        String favoriteDayOfWeek = calculateFavoriteDayOfWeek(eventData);
        String favoriteTimeSlot = calculateFavoriteTimeSlot(eventData);
        int longestStreakWeeks = calculateLongestStreakWeeks(eventData);
        List<SportBreakdown> sportsBreakdown = calculateSportsBreakdown(eventData);

        SportshubWrappedData wrappedData = new SportshubWrappedData(
                organiserName,
                organiserId,
                year,
                dateRange,
                eventsCreated,
                ticketsSold,
                totalSales,
                totalEventViews,
                topRegularAttendees,
                mostPopularEvent,
                minutesSavedBookkeeping,
                feesSavedVsEventbrite,
                wrappedId,
                attendeeRetention.uniqueAttendees(),
                attendeeRetention.repeatAttendeeRate(),
                soldOutEvents,
                totalHoursHosted,
                busiestMonth.monthName(),
                busiestMonth.eventCount(),
                favoriteDayOfWeek,
                favoriteTimeSlot,
                longestStreakWeeks,
                sportsBreakdown,
                topEvents);

        // Cache the generated data
        WrappedRepository.saveWrappedData(organiserId, year, wrappedData);

        logger.info("Successfully generated and cached wrapped data for organiserId: {}, year: {}", organiserId, year);
        return wrappedData;
    }

    /**
     * Gets the organiser's display name.
     * 
     * @param userData The user data
     * @return The organiser's name, or "Organiser" if not available
     */
    private static String getOrganiserName(UserData userData) {
        if (userData == null) {
            return "Organiser";
        }
        String firstName = userData.getFirstName();
        return (firstName != null && !firstName.isEmpty()) ? firstName : "Organiser";
    }

    /**
     * Calculates the date range for the wrapped data using Sydney timezone.
     *
     * @param year The year
     * @return The date range
     */
    static DateRange calculateDateRange(int year) {
        return calculateDateRange(year, LocalDate.now(SYDNEY_TIMEZONE));
    }

    static DateRange calculateDateRange(int year, LocalDate today) {
        LocalDate from = LocalDate.of(year, 1, 1);
        LocalDate yearEnd = LocalDate.of(year, 12, 31);
        LocalDate to = today.isAfter(yearEnd) ? yearEnd : today;
        return new DateRange(from.format(DateTimeFormatter.ISO_LOCAL_DATE),
                to.format(DateTimeFormatter.ISO_LOCAL_DATE));
    }

    static boolean isTimestampInSydneyDateRange(Timestamp timestamp, DateRange dateRange) {
        if (timestamp == null || dateRange == null) {
            return false;
        }
        LocalDate sydneyDate = timestamp.toDate().toInstant().atZone(SYDNEY_TIMEZONE).toLocalDate();
        return TimeUtils.isDateInRange(sydneyDate, dateRange);
    }

    private static List<EventData> getAllOrganiserEventsInDateRange(List<String> eventIds, DateRange dateRange) {
        if (eventIds == null || eventIds.isEmpty()) {
            return Collections.emptyList();
        }
        return eventIds.stream()
                .filter(id -> id != null && !id.isEmpty())
                .map(EventsRepository::getEventById)
                .filter(Optional::isPresent)
                .map(Optional::get)
                .filter(event -> isTimestampInSydneyDateRange(event.getStartDate(), dateRange))
                .toList();
    }

    private static Map<String, EventMetadata> getAllOrganiserEventMetadataForEventsInDateRange(List<EventData> eventData) {
        return eventData.stream()
                .map(EventData::getEventId)
                .collect(Collectors.toMap(Function.identity(), eventId -> EventsRepository.getEventMetadataById(eventId).orElse(null)))
                .entrySet()
                .stream()
                .filter(entry -> entry.getValue() != null)
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /**
     * Builds a map of EventId -> Map<Order, List<Ticket>> for all events.
     * This consolidates all order and ticket data for metric calculations.
     *
     * @param eventData List of event data
     * @param eventMetadata List of event metadata
     * @return Map of EventId -> Map<Order, List<Ticket>>
     */
    private static Map<String, Map<Order, List<Ticket>>> buildEventOrderTicketMap(
            List<EventData> eventData, 
            Map<String, EventMetadata> eventMetadataMap) {
        
        Map<String, Map<Order, List<Ticket>>> eventOrderTicketMap = new HashMap<>();

        for (EventData event : eventData) {
            String eventId = event.getEventId();
            EventMetadata metadata = eventMetadataMap.get(eventId);
            
            if (metadata != null && metadata.getOrderIds() != null && !metadata.getOrderIds().isEmpty()) {
                Map<Order, List<Ticket>> orderTicketsMap = TicketsService.getOrdersAndTickets(metadata.getOrderIds());
                eventOrderTicketMap.put(eventId, orderTicketsMap);
            }
        }

        logger.info("Built eventOrderTicketMap for {} events", eventOrderTicketMap.size());
        return eventOrderTicketMap;
    }

    /**
     * Calculates the number of events created by the organiser in the given year.
     * @param eventData The list of event data
     * @return The number of events created
     */
    private static int calculateEventsCreated(List<EventData> eventData) {
        return (eventData != null) ? eventData.size() : 0;
    }

    /**
     * Calculates the total number of tickets sold across all events.
     *
     * @param eventOrderTicketMap Map of EventId -> Map<Order, List<Ticket>>
     * @return The total tickets sold
     */
    private static int calculateTicketsSold(Map<String, Map<Order, List<Ticket>>> eventOrderTicketMap) {
        if (eventOrderTicketMap == null || eventOrderTicketMap.isEmpty()) {
            return 0;
        }
        return eventOrderTicketMap.values().stream()
                .filter(map -> map != null)
                .map(TicketsService::calculateTotalTicketCount)
                .reduce(0, Integer::sum);
    }

    /**
     * Calculates the total sales volume in cents for the given year.
     *
     * @param eventOrderTicketMap Map of EventId -> Map<Order, List<Ticket>>
     * @return The total sales in cents
     */
    private static long calculateTotalSales(Map<String, Map<Order, List<Ticket>>> eventOrderTicketMap) {
        if (eventOrderTicketMap == null || eventOrderTicketMap.isEmpty()) {
            return 0L;
        }
        return eventOrderTicketMap.values().stream()
                .filter(map -> map != null)
                .map(TicketsService::calculateNetSales)
                .reduce(0L, Long::sum);
    }

    /**
     * Calculates the total event views across all events in the given year.
     *
     * @param eventData List of event data
     * @return The total event views
     */
    private static int calculateTotalEventViews(List<EventData> eventData) {
        if (eventData == null || eventData.isEmpty()) {
            return 0;
        }
        return eventData.stream()
                .filter(event -> event != null)
                .map(EventData::getAccessCount)
                .reduce(0, Integer::sum);
    }

    /**
     * Calculates the top 10 regular attendees for the organiser's events.
     * Groups orders by email and selects the most frequent fullName for each email.
     *
     * @param eventOrderTicketMap Map of EventId -> Map<Order, List<Ticket>>
     * @return List of up to 10 top attendees sorted by ticket count descending
     */
    static List<TopAttendee> calculateTopRegularAttendees(
            Map<String, Map<Order, List<Ticket>>> eventOrderTicketMap) {
        
        if (eventOrderTicketMap == null || eventOrderTicketMap.isEmpty()) {
            return Collections.emptyList();
        }

        // Map of email -> (Map of fullName -> count, total tickets)
        Map<String, AttendeeData> attendeeMap = new HashMap<>();

        for (Map<Order, List<Ticket>> orderTicketsMap : eventOrderTicketMap.values()) {
            if (orderTicketsMap == null) {
                continue;
            }
            for (Order order : orderTicketsMap.keySet()) {
                if (order == null) {
                    continue;
                }
                
                String email = order.getEmail();
                if (email == null || email.isEmpty()) {
                    continue;
                }

                String fullName = order.getFullName();
                if (fullName == null || fullName.isEmpty()) {
                    fullName = "Unknown";
                }
                
                List<String> tickets = order.getTickets();
                int ticketCount = (tickets != null) ? tickets.size() : 0;

                AttendeeData data = attendeeMap.computeIfAbsent(email, k -> new AttendeeData());
                data.totalTickets += ticketCount;
                data.nameFrequency.merge(fullName, 1, Integer::sum);
            }
        }

        // Convert to TopAttendee list and sort by ticket count
        return attendeeMap.entrySet().stream()
                .map(entry -> {
                    String email = entry.getKey();
                    AttendeeData data = entry.getValue();
                    // Get the most frequent name
                    String mostFrequentName = data.nameFrequency.entrySet().stream()
                            .max(Map.Entry.comparingByValue())
                            .map(Map.Entry::getKey)
                            .orElse("Unknown");
                    return new TopAttendee(mostFrequentName, email, data.totalTickets);
                })
                .sorted((a, b) -> Integer.compare(b.getAttendanceCount(), a.getAttendanceCount()))
                .limit(10)
                .toList();
    }

    /**
     * Helper class to track attendee data during calculation.
     */
    private static class AttendeeData {
        int totalTickets = 0;
        Map<String, Integer> nameFrequency = new HashMap<>();
    }

    /**
     * Finds the top 5 events ranked by net sales revenue descending, with page views descending as tie-breaker.
     * The first element is also used as Event of the Year so both slides always agree.
     *
     * @param eventData List of event data
     * @param eventOrderTicketMap Map of event orders and tickets
     * @return Up to 5 top events
     */
    static List<MostPopularEvent> calculateTopEventsByRevenue(
            List<EventData> eventData,
            Map<String, Map<Order, List<Ticket>>> eventOrderTicketMap) {
        if (eventData == null || eventData.isEmpty()) {
            return Collections.emptyList();
        }

        return eventData.stream()
                .filter(event -> event != null && event.getEventId() != null && !event.getEventId().isEmpty())
                .map(event -> {
                    String eventId = event.getEventId();
                    Map<Order, List<Ticket>> orderTicketsMap = (eventOrderTicketMap != null)
                            ? eventOrderTicketMap.getOrDefault(eventId, Map.of())
                            : Map.of();
                    long revenue = TicketsService.calculateNetSales(orderTicketsMap);
                    String image = (event.getImage() != null) ? event.getImage() : "";
                    String name = (event.getName() != null) ? event.getName() : "Unnamed Event";
                    int accessCount = event.getAccessCount();
                    return new MostPopularEvent(eventId, image, name, accessCount, revenue);
                })
                .filter(event -> event.getRevenue() > 0 || event.getAttendance() > 0)
                .sorted(Comparator.comparingLong(MostPopularEvent::getRevenue).reversed()
                        .thenComparing(Comparator.comparingInt(MostPopularEvent::getAttendance).reversed())
                        .thenComparing(MostPopularEvent::getEventId))
                .limit(5)
                .toList();
    }

    /**
     * Calculates the estimated minutes saved on bookkeeping.
     * Source: find average time to check bank transfer and verify booking, multiply
     * by tickets sold
     *
     * @param organiserId The organiser's user ID
     * @param year        The year to calculate for
     * @param ticketsSold The number of tickets sold (used in calculation)
     * @return The estimated minutes saved
     */
    private static int calculateMinutesSavedBookkeeping(int ticketsSold) {
        return ticketsSold * AVG_MINUTES_PER_BANK_TRANSFER_VERIFICATION;
    }

    /**
     * Calculates the fees saved compared to using Eventbrite.
     * Source: calculate total volume and compare Eventbrite fees vs Sportshub fees
     *
     * @param totalSales  The total sales volume in cents
     * @param ticketsSold The number of tickets sold
     * @return The fees saved in cents
     */
    private static long calculateFeesSavedVsEventbrite(long totalSales, int ticketsSold) {
        // Eventbrite: 5.35% of sales + $1.19 per ticket
        long eventbriteFees = Math.round(totalSales * EVENTBRITE_FEE_PERCENTAGE) 
                + (ticketsSold * EVENTBRITE_FEE_PER_TICKET_CENTS);
        
        // Sportshub: Stripe (1.65% + $0.30/ticket) + Sportshub (1.0% of sales)
        long sportshubFees = Math.round(totalSales * STRIPE_FEE_PERCENTAGE) 
                + (ticketsSold * STRIPE_FEE_PER_TICKET_CENTS) 
                + Math.round(totalSales * SPORTSHUB_FEE_PERCENTAGE);
        
        return eventbriteFees - sportshubFees;
    }

    record AttendeeRetention(int uniqueAttendees, int repeatAttendeeRate) {}

    record BusiestMonth(String monthName, int eventCount) {}

    static AttendeeRetention calculateAttendeeRetention(
            Map<String, Map<Order, List<Ticket>>> eventOrderTicketMap) {
        if (eventOrderTicketMap == null || eventOrderTicketMap.isEmpty()) {
            return new AttendeeRetention(0, 0);
        }

        Map<String, Set<String>> attendeeEvents = new HashMap<>();

        for (Map.Entry<String, Map<Order, List<Ticket>>> eventEntry : eventOrderTicketMap.entrySet()) {
            String eventId = eventEntry.getKey();
            Map<Order, List<Ticket>> orderTicketsMap = eventEntry.getValue();
            if (eventId == null || orderTicketsMap == null) {
                continue;
            }
            for (Order order : orderTicketsMap.keySet()) {
                if (order == null || order.getEmail() == null) {
                    continue;
                }
                String normalizedEmail = order.getEmail().trim().toLowerCase(Locale.ENGLISH);
                if (normalizedEmail.isEmpty()) {
                    continue;
                }
                attendeeEvents.computeIfAbsent(normalizedEmail, k -> new HashSet<>()).add(eventId);
            }
        }

        int uniqueAttendees = attendeeEvents.size();
        if (uniqueAttendees == 0) {
            return new AttendeeRetention(0, 0);
        }

        long repeatAttendees = attendeeEvents.values().stream()
                .filter(events -> events.size() >= 2)
                .count();
        int repeatRate = (int) Math.round((repeatAttendees * 100.0) / uniqueAttendees);
        return new AttendeeRetention(uniqueAttendees, repeatRate);
    }

    static int calculateSoldOutEvents(List<EventData> eventData) {
        if (eventData == null || eventData.isEmpty()) {
            return 0;
        }
        int soldOut = 0;
        for (EventData event : eventData) {
            if (event == null) {
                continue;
            }
            if (isEventSoldOut(event)) {
                soldOut++;
            }
        }
        return soldOut;
    }

    private static boolean isEventSoldOut(EventData event) {
        Map<String, EventTicketType> ticketTypes = event.getEventTicketTypes();
        if (ticketTypes != null && !ticketTypes.isEmpty()) {
            int totalCapacity = 0;
            int totalVacancy = 0;
            for (EventTicketType ticketType : ticketTypes.values()) {
                if (ticketType == null || ticketType.getCapacity() == null) {
                    continue;
                }
                totalCapacity += ticketType.getCapacity();
                totalVacancy += Math.max(0, ticketType.getVacancy() != null ? ticketType.getVacancy() : 0);
            }
            return totalCapacity > 0 && totalVacancy == 0;
        }

        Integer capacity = event.getCapacity();
        Integer vacancy = event.getVacancy();
        return capacity != null && capacity > 0 && vacancy != null && vacancy <= 0;
    }

    static int calculateTotalHoursHosted(List<EventData> eventData) {
        if (eventData == null || eventData.isEmpty()) {
            return 0;
        }
        long totalMinutes = 0;
        for (EventData event : eventData) {
            if (event == null || event.getStartDate() == null || event.getEndDate() == null) {
                continue;
            }
            Instant start = event.getStartDate().toDate().toInstant();
            Instant end = event.getEndDate().toDate().toInstant();
            long minutes = ChronoUnit.MINUTES.between(start, end);
            // Ignore malformed durations over 24 hours so placeholder dates do not skew court hours
            if (minutes > 0 && minutes <= 24 * 60) {
                totalMinutes += minutes;
            }
        }
        return (int) Math.round(totalMinutes / 60.0);
    }

    static BusiestMonth calculateBusiestMonth(List<EventData> eventData) {
        if (eventData == null || eventData.isEmpty()) {
            return new BusiestMonth(null, 0);
        }
        Map<Month, Integer> monthCounts = new EnumMap<>(Month.class);
        for (EventData event : eventData) {
            if (event == null || event.getStartDate() == null) {
                continue;
            }
            Month month = event.getStartDate().toDate().toInstant().atZone(SYDNEY_TIMEZONE).getMonth();
            monthCounts.merge(month, 1, Integer::sum);
        }
        if (monthCounts.isEmpty()) {
            return new BusiestMonth(null, 0);
        }
        Map.Entry<Month, Integer> busiest = monthCounts.entrySet().stream()
                .max(Comparator.comparingInt(Map.Entry<Month, Integer>::getValue)
                        .thenComparingInt(entry -> -entry.getKey().getValue()))
                .orElse(null);
        if (busiest == null) {
            return new BusiestMonth(null, 0);
        }
        return new BusiestMonth(
                busiest.getKey().getDisplayName(TextStyle.FULL, Locale.ENGLISH),
                busiest.getValue());
    }

    static String calculateFavoriteDayOfWeek(List<EventData> eventData) {
        if (eventData == null || eventData.isEmpty()) {
            return null;
        }
        Map<DayOfWeek, Integer> dayCounts = new EnumMap<>(DayOfWeek.class);
        for (EventData event : eventData) {
            if (event == null || event.getStartDate() == null) {
                continue;
            }
            DayOfWeek day = event.getStartDate().toDate().toInstant().atZone(SYDNEY_TIMEZONE).getDayOfWeek();
            dayCounts.merge(day, 1, Integer::sum);
        }
        return dayCounts.entrySet().stream()
                .max(Comparator.comparingInt(Map.Entry<DayOfWeek, Integer>::getValue)
                        .thenComparingInt(entry -> -entry.getKey().getValue()))
                .map(entry -> entry.getKey().getDisplayName(TextStyle.FULL, Locale.ENGLISH))
                .orElse(null);
    }

    static String calculateFavoriteTimeSlot(List<EventData> eventData) {
        if (eventData == null || eventData.isEmpty()) {
            return null;
        }
        Map<String, Integer> slotCounts = new HashMap<>();
        for (EventData event : eventData) {
            if (event == null || event.getStartDate() == null) {
                continue;
            }
            ZonedDateTime start = event.getStartDate().toDate().toInstant().atZone(SYDNEY_TIMEZONE);
            int hour = start.getHour();
            String slot;
            if (hour >= 5 && hour < 12) {
                slot = "Morning";
            } else if (hour >= 12 && hour < 17) {
                slot = "Afternoon";
            } else if (hour >= 17 && hour < 21) {
                slot = "Evening";
            } else {
                slot = "Night";
            }
            slotCounts.merge(slot, 1, Integer::sum);
        }
        return slotCounts.entrySet().stream()
                .max(Comparator.comparingInt(Map.Entry<String, Integer>::getValue)
                        .thenComparing(Map.Entry::getKey))
                .map(Map.Entry::getKey)
                .orElse(null);
    }

    static int calculateLongestStreakWeeks(List<EventData> eventData) {
        if (eventData == null || eventData.isEmpty()) {
            return 0;
        }
        TreeSet<LocalDate> weekStarts = new TreeSet<>();
        for (EventData event : eventData) {
            if (event == null || event.getStartDate() == null) {
                continue;
            }
            LocalDate sydneyDate = event.getStartDate().toDate().toInstant().atZone(SYDNEY_TIMEZONE).toLocalDate();
            weekStarts.add(sydneyDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)));
        }

        int longest = 0;
        int current = 0;
        LocalDate previousWeek = null;
        for (LocalDate week : weekStarts) {
            if (previousWeek != null && previousWeek.plusWeeks(1).equals(week)) {
                current++;
            } else {
                current = 1;
            }
            if (current > longest) {
                longest = current;
            }
            previousWeek = week;
        }
        return longest;
    }

    static List<SportBreakdown> calculateSportsBreakdown(List<EventData> eventData) {
        if (eventData == null || eventData.isEmpty()) {
            return Collections.emptyList();
        }
        Map<String, Integer> sportCounts = new HashMap<>();
        for (EventData event : eventData) {
            if (event == null || event.getSport() == null) {
                continue;
            }
            String normalizedSport = event.getSport().trim().toLowerCase(Locale.ENGLISH);
            if (normalizedSport.isEmpty()) {
                continue;
            }
            sportCounts.merge(normalizedSport, 1, Integer::sum);
        }
        return sportCounts.entrySet().stream()
                .sorted(Comparator.comparingInt(Map.Entry<String, Integer>::getValue).reversed()
                        .thenComparing(Map.Entry::getKey))
                .map(entry -> new SportBreakdown(entry.getKey(), entry.getValue()))
                .toList();
    }

    /**
     * Forces regeneration of wrapped data, bypassing the cache.
     *
     * @param organiserId The organiser's user ID
     * @param year        The year for the wrapped data
     * @return The freshly generated wrapped data
     */
    public static SportshubWrappedData regenerateWrappedData(String organiserId, int year) throws Exception {
        logger.info("Force regenerating wrapped data for organiserId: {}, year: {}", organiserId, year);
        // Generate fresh data (saveWrappedData will overwrite any existing data)
        return generateWrappedData(organiserId, year);
    }

}
