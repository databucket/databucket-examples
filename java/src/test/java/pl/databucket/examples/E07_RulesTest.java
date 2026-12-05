package pl.databucket.examples;

import org.junit.jupiter.api.Test;
import pl.databucket.client.Bucket;
import pl.databucket.client.DataRow;
import pl.databucket.client.Rule;
import pl.databucket.client.Rules;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Example 7: rules in depth - every kind of rule, each one checked against the rows it finds.
 * <p>
 * A rule compares a property of the data - a path such as {@code $.appearance.height.value}, as deep as the data is
 * nested - or a field of the row (id, tag, reserved, owner...) with a value. The type of the value decides how they
 * are compared: a number as a number, true / false as a boolean, a date text ({@code 2026-01-01T00:00:00.000Z}, or
 * relative: {@code @now-2h}) as a date, any other text as text.
 * <p>
 * Each test finds the rows of a few rules and checks in Java that every row found really matches, so it also shows
 * what a rule means.
 */
class E07_RulesTest {

    // the rows as maps: all the properties, not only those of the User record
    static final Bucket<Map<String, Object>> USERS = Demo.DATABUCKET.bucket("dev-users");

    @Test
    void text() {
        check("from Poland",
                Rule.property("$.address.country").eq("PL"),
                row -> "PL".equals(text(row, "$.address.country")));
        check("not active",
                Rule.property("$.account.status").ne("active"),
                row -> !"active".equals(text(row, "$.account.status")));
        check("from London, Paris, Berlin or Warsaw",
                Rule.property("$.address.city").in("London", "Paris", "Berlin", "Warsaw"),
                row -> List.of("London", "Paris", "Berlin", "Warsaw").contains(text(row, "$.address.city")));
        check("with an account other than standard",
                Rule.property("$.account.type").notIn("standard"),
                row -> !"standard".equals(text(row, "$.account.type")));
        // like: % = any text, _ = one character; case sensitive
        check("with a Gmail address",
                Rule.property("$.contact.email").like("%@gmail.com"),
                row -> text(row, "$.contact.email").endsWith("@gmail.com"));
        check("whose last name doesn't end with 'son'",
                Rule.property("$.lastName").notLike("%son"),
                row -> !text(row, "$.lastName").endsWith("son"));
        // regular expressions (POSIX): a match anywhere in the text, ^ and $ anchor it
        check("with a Polish phone number",
                Rule.property("$.contact.phone").matches("^\\+48 "),
                row -> text(row, "$.contact.phone").startsWith("+48 "));
        check("whose first name starts with 'an', any case",
                Rule.property("$.firstName").matchesIgnoreCase("^an"),
                row -> text(row, "$.firstName").toLowerCase().startsWith("an"));
    }

    @Test
    void numbers() {
        check("with more than 5000 loyalty points",
                Rule.property("$.account.loyaltyPoints").gt(5000),
                row -> number(row, "$.account.loyaltyPoints") > 5000);
        // between includes both ends
        check("180-190 cm tall",
                Rule.property("$.appearance.height.value").between(180, 190),
                row -> number(row, "$.appearance.height.value") >= 180 && number(row, "$.appearance.height.value") <= 190);
        check("with a negative balance",
                Rule.property("$.payment.balance").lt(0),
                row -> number(row, "$.payment.balance") < 0);
        check("whose last payment was at least 99.99",
                Rule.property("$.payment.lastPayment.amount").ge(99.99),
                row -> number(row, "$.payment.lastPayment.amount") >= 99.99);
    }

    @Test
    void booleans() {
        check("with glasses",
                Rule.property("$.appearance.features.glasses").eq(true),
                row -> Boolean.TRUE.equals(value(row, "$.appearance.features.glasses")));
        check("without the newsletter",
                Rule.property("$.account.newsletter").eq(false),
                row -> Boolean.FALSE.equals(value(row, "$.account.newsletter")));
    }

    @Test
    void dates() {
        // the format of the dates in the data: yyyy-MM-ddTHH:mm:ss.SSSZ - so the texts compare like the dates
        check("who signed in since June 2026",
                Rule.property("$.account.lastLoginAt").ge("2026-06-01T00:00:00.000Z"),
                row -> text(row, "$.account.lastLoginAt").compareTo("2026-06-01T00:00:00.000Z") >= 0);
        check("registered before 2024",
                Rule.property("$.account.registeredAt").lt("2024-01-01T00:00:00.000Z"),
                row -> text(row, "$.account.registeredAt").compareTo("2024-01-01T00:00:00.000Z") < 0);
        // relative to now: @now, @now-2h, @now+1d (s, m, h, d, w); 104 weeks = 728 days
        // (checked with a day to spare: the server reads the dates in its own time zone)
        Instant twoYearsAgo = Instant.now().minus(Duration.ofDays(727));
        check("registered more than two years ago",
                Rule.property("$.account.registeredAt").lt("@now-104w"),
                row -> Instant.parse(text(row, "$.account.registeredAt")).isBefore(twoYearsAgo));
    }

    @Test
    void missingValues() {
        // exists: the property is in the data (a whole object here), whatever its value
        check("with a company",
                Rule.property("$.company").exists(),
                row -> value(row, "$.company") != null);
        check("without a company",
                Rule.property("$.company").notExists(),
                row -> value(row, "$.company") == null);
        // empty: missing, null or an empty text
        check("without a mobile number",
                Rule.property("$.contact.mobile").isEmpty(),
                row -> text(row, "$.contact.mobile") == null || text(row, "$.contact.mobile").isEmpty());
        check("with an IBAN",
                Rule.property("$.payment.iban").isNotEmpty(),
                row -> text(row, "$.payment.iban") != null && !text(row, "$.payment.iban").isEmpty());
    }

    @Test
    void fieldsOfTheRow() {
        check("not reserved",
                Rule.reserved().eq(false),
                row -> !row.isReserved());
        check("without a tag",
                Rule.tagId().isNull(),
                row -> row.getTagId() == null);
        check("among the first 100 rows",
                Rule.id().between(1, 100),
                row -> row.getId() >= 1 && row.getId() <= 100);
        // fields and properties mix freely
        check("free VIPs",
                Rules.where(Rule.reserved().eq(false), Rule.property("$.account.type").eq("vip")),
                row -> !row.isReserved() && "vip".equals(text(row, "$.account.type")));
    }

    @Test
    void nestedRules() {
        // from Poland or Germany, and (a VIP in debt, or not verified and working in IT)
        Rule vipInDebt = Rule.and(
                Rule.property("$.account.type").eq("vip"),
                Rule.property("$.payment.balance").lt(0));
        Rule notVerifiedInIt = Rule.and(
                Rule.property("$.company.industry").eq("it"),
                Rule.not(Rule.property("$.account.verified").eq(true)));
        Rules rules = Rules.where(
                Rule.property("$.address.country").in("PL", "DE"),
                Rule.or(vipInDebt, notVerifiedInIt));

        check("from PL or DE, and a VIP in debt or not verified in IT", rules, row ->
                List.of("PL", "DE").contains(text(row, "$.address.country"))
                        && ("vip".equals(text(row, "$.account.type")) && number(row, "$.payment.balance") < 0
                        || "it".equals(text(row, "$.company.industry")) && !Boolean.TRUE.equals(value(row, "$.account.verified"))));

        // the same in the API "rules" format, e.g. copied from the "API request" tab of the rich filter
        Rules sameRules = Rules.fromRules(List.of(
                List.of("$.address.country", "in", List.of("PL", "DE")),
                Map.of("or", List.of(
                        Map.of("and", List.of(
                                List.of("$.account.type", "==", "vip"),
                                List.of("$.payment.balance", "<", 0))),
                        Map.of("and", List.of(
                                List.of("$.company.industry", "==", "it"),
                                Map.of("!", List.of("$.account.verified", "==", true))))))));
        assertEquals(USERS.count(rules), USERS.count(sameRules));
    }

    // ---- helpers

    static void check(String description, Rule rule, Predicate<DataRow<Map<String, Object>>> matches) {
        check(description, Rules.where(rule), matches);
    }

    /** Prints how many users match, then checks that there are some and that each one found (up to 100) matches. */
    static void check(String description, Rules rules, Predicate<DataRow<Map<String, Object>>> matches) {
        System.out.printf("%5d users %s%n", USERS.count(rules), description);
        List<DataRow<Map<String, Object>>> rows = USERS.find(rules).limit(100).fetch().getRows();
        assertFalse(rows.isEmpty(), "No user " + description);
        for (DataRow<Map<String, Object>> row : rows)
            assertTrue(matches.test(row), "User " + row.getId() + " found as " + description + ": " + row.getProperties());
    }

    /** The value of a property path such as $.payment.card.brand; null when it is missing. */
    static Object value(DataRow<Map<String, Object>> row, String path) {
        Object value = row.getProperties();
        for (String key : path.substring(2).split("\\."))
            value = value instanceof Map<?, ?> map ? map.get(key) : null;
        return value;
    }

    static String text(DataRow<Map<String, Object>> row, String path) {
        Object value = value(row, path);
        return value == null ? null : value.toString();
    }

    static double number(DataRow<Map<String, Object>> row, String path) {
        return ((Number) value(row, path)).doubleValue();
    }
}
