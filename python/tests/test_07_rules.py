"""Example 7: rules in depth - every kind of rule, each one checked against the rows it finds.

A rule compares a property of the data - a path such as $.appearance.height.value, as deep as the data is nested - or a
field of the row (id, tag, reserved, owner...) with a value. The type of the value decides how they are compared: a
number as a number, True / False as a boolean, a date text (2026-01-01T00:00:00.000Z, or relative: @now-2h) as a date,
any other text as text.

Each test finds the rows of a few rules and checks in Python that every row found really matches, so it also shows
what a rule means.
"""

from collections.abc import Callable
from datetime import datetime, timedelta, timezone
from typing import Any

from databucket import Bucket, DataRow, Rule, Rules

Row = DataRow[dict[str, Any]]


def test_text(users: Bucket[Any]) -> None:
    check(users, "from Poland",
          Rule.property("$.address.country").eq("PL"),
          lambda row: value(row, "$.address.country") == "PL")
    check(users, "not active",
          Rule.property("$.account.status").ne("active"),
          lambda row: value(row, "$.account.status") != "active")
    check(users, "from London, Paris, Berlin or Warsaw",
          Rule.property("$.address.city").in_("London", "Paris", "Berlin", "Warsaw"),
          lambda row: value(row, "$.address.city") in ("London", "Paris", "Berlin", "Warsaw"))
    check(users, "with an account other than standard",
          Rule.property("$.account.type").not_in("standard"),
          lambda row: value(row, "$.account.type") != "standard")
    # like: % = any text, _ = one character; case sensitive
    check(users, "with a Gmail address",
          Rule.property("$.contact.email").like("%@gmail.com"),
          lambda row: value(row, "$.contact.email").endswith("@gmail.com"))
    check(users, "whose last name doesn't end with 'son'",
          Rule.property("$.lastName").not_like("%son"),
          lambda row: not value(row, "$.lastName").endswith("son"))
    # regular expressions (POSIX): a match anywhere in the text, ^ and $ anchor it
    check(users, "with a Polish phone number",
          Rule.property("$.contact.phone").matches(r"^\+48 "),
          lambda row: value(row, "$.contact.phone").startswith("+48 "))
    check(users, "whose first name starts with 'an', any case",
          Rule.property("$.firstName").matches_ignore_case("^an"),
          lambda row: value(row, "$.firstName").lower().startswith("an"))


def test_numbers(users: Bucket[Any]) -> None:
    check(users, "with more than 5000 loyalty points",
          Rule.property("$.account.loyaltyPoints").gt(5000),
          lambda row: value(row, "$.account.loyaltyPoints") > 5000)
    # between includes both ends
    check(users, "180-190 cm tall",
          Rule.property("$.appearance.height.value").between(180, 190),
          lambda row: 180 <= value(row, "$.appearance.height.value") <= 190)
    check(users, "with a negative balance",
          Rule.property("$.payment.balance").lt(0),
          lambda row: value(row, "$.payment.balance") < 0)
    check(users, "whose last payment was at least 99.99",
          Rule.property("$.payment.lastPayment.amount").ge(99.99),
          lambda row: value(row, "$.payment.lastPayment.amount") >= 99.99)


def test_booleans(users: Bucket[Any]) -> None:
    check(users, "with glasses",
          Rule.property("$.appearance.features.glasses").eq(True),
          lambda row: value(row, "$.appearance.features.glasses") is True)
    check(users, "without the newsletter",
          Rule.property("$.account.newsletter").eq(False),
          lambda row: value(row, "$.account.newsletter") is False)


def test_dates(users: Bucket[Any]) -> None:
    # the format of the dates in the data: yyyy-MM-ddTHH:mm:ss.SSSZ - so the texts compare like the dates
    check(users, "who signed in since June 2026",
          Rule.property("$.account.lastLoginAt").ge("2026-06-01T00:00:00.000Z"),
          lambda row: value(row, "$.account.lastLoginAt") >= "2026-06-01T00:00:00.000Z")
    check(users, "registered before 2024",
          Rule.property("$.account.registeredAt").lt("2024-01-01T00:00:00.000Z"),
          lambda row: value(row, "$.account.registeredAt") < "2024-01-01T00:00:00.000Z")
    # relative to now: @now, @now-2h, @now+1d (s, m, h, d, w); 104 weeks = 728 days
    # (checked with a day to spare: the server reads the dates in its own time zone)
    two_years_ago = datetime.now(timezone.utc) - timedelta(days=727)
    check(users, "registered more than two years ago",
          Rule.property("$.account.registeredAt").lt("@now-104w"),
          lambda row: datetime.fromisoformat(value(row, "$.account.registeredAt").replace("Z", "+00:00")) < two_years_ago)


def test_missing_values(users: Bucket[Any]) -> None:
    # exists: the property is in the data (a whole object here), whatever its value
    check(users, "with a company",
          Rule.property("$.company").exists(),
          lambda row: value(row, "$.company") is not None)
    check(users, "without a company",
          Rule.property("$.company").not_exists(),
          lambda row: value(row, "$.company") is None)
    # empty: missing, null or an empty text
    check(users, "without a mobile number",
          Rule.property("$.contact.mobile").is_empty(),
          lambda row: not value(row, "$.contact.mobile"))
    check(users, "with an IBAN",
          Rule.property("$.payment.iban").is_not_empty(),
          lambda row: bool(value(row, "$.payment.iban")))


def test_fields_of_the_row(users: Bucket[Any]) -> None:
    check(users, "not reserved",
          Rule.reserved().eq(False),
          lambda row: not row.reserved)
    check(users, "without a tag",
          Rule.tag_id().is_null(),
          lambda row: row.tag_id is None)
    check(users, "among the first 100 rows",
          Rule.id().between(1, 100),
          lambda row: 1 <= row.id <= 100)
    # fields and properties mix freely
    check(users, "free VIPs",
          Rules.where(Rule.reserved().eq(False), Rule.property("$.account.type").eq("vip")),
          lambda row: not row.reserved and value(row, "$.account.type") == "vip")


def test_nested_rules(users: Bucket[Any]) -> None:
    # from Poland or Germany, and (a VIP in debt, or not verified and working in IT)
    # & = and, | = or, ~ = not (or Rule.and_(), Rule.or_(), Rule.not_()); mind the parentheses
    vip_in_debt = Rule.property("$.account.type").eq("vip") & Rule.property("$.payment.balance").lt(0)
    not_verified_in_it = Rule.property("$.company.industry").eq("it") & ~Rule.property("$.account.verified").eq(True)
    rules = Rules.where(
        Rule.property("$.address.country").in_("PL", "DE"),
        vip_in_debt | not_verified_in_it,
    )

    check(users, "from PL or DE, and a VIP in debt or not verified in IT", rules,
          lambda row: value(row, "$.address.country") in ("PL", "DE")
          and ((value(row, "$.account.type") == "vip" and value(row, "$.payment.balance") < 0)
               or (value(row, "$.company.industry") == "it" and value(row, "$.account.verified") is not True)))

    # the same in the API "rules" format, e.g. copied from the "API request" tab of the rich filter
    same_rules = Rules.from_rules([
        ["$.address.country", "in", ["PL", "DE"]],
        {"or": [
            {"and": [["$.account.type", "==", "vip"], ["$.payment.balance", "<", 0]]},
            {"and": [["$.company.industry", "==", "it"], {"!": ["$.account.verified", "==", True]}]},
        ]},
    ])
    assert users.count(rules) == users.count(same_rules)


# ---- helpers

def check(users: Bucket[Any], description: str, rules: Rule | Rules, matches: Callable[[Row], bool]) -> None:
    """Prints how many users match, then checks that there are some and that each one found (up to 100) matches."""
    if isinstance(rules, Rule):
        rules = Rules.where(rules)
    print(f"{users.count(rules):5} users {description}")
    rows = users.find(rules).limit(100).fetch().rows
    assert rows, f"No user {description}"
    for row in rows:
        assert matches(row), f"User {row.id} found as {description}: {row.properties}"


def value(row: Row, path: str) -> Any:
    """The value of a property path such as $.payment.card.brand; None when it is missing."""
    result: Any = row.properties
    for key in path[2:].split("."):
        result = result.get(key) if isinstance(result, dict) else None
    return result
