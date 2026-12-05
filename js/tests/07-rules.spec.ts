/**
 * Example 7: rules in depth - every kind of rule, each one checked against the rows it finds.
 *
 * A rule compares a property of the data - a path such as $.appearance.height.value, as deep as the data is nested -
 * or a field of the row (id, tag, reserved, owner...) with a value. The type of the value decides how they are
 * compared: a number as a number, true / false as a boolean, a date text (2026-01-01T00:00:00.000Z, or relative:
 * @now-2h) as a date, any other text as text.
 *
 * Each test finds the rows of a few rules and checks in TypeScript that every row found really matches, so it also
 * shows what a rule means.
 */
import { Rule, Rules, type DataRow } from 'databucket-client';
import { databucket, expect, test } from './fixtures';

type Row = DataRow<Record<string, unknown>>;

// the rows as plain objects: all the properties, not only those of the User type
const users = databucket.bucket<Record<string, unknown>>('dev-users');

test('text', async () => {
  await check('from Poland',
    Rule.property('$.address.country').eq('PL'),
    (row) => text(row, '$.address.country') === 'PL');
  await check('not active',
    Rule.property('$.account.status').ne('active'),
    (row) => text(row, '$.account.status') !== 'active');
  await check('from London, Paris, Berlin or Warsaw',
    Rule.property('$.address.city').in('London', 'Paris', 'Berlin', 'Warsaw'),
    (row) => ['London', 'Paris', 'Berlin', 'Warsaw'].includes(text(row, '$.address.city')));
  await check('with an account other than standard',
    Rule.property('$.account.type').notIn('standard'),
    (row) => text(row, '$.account.type') !== 'standard');
  // like: % = any text, _ = one character; case sensitive
  await check('with a Gmail address',
    Rule.property('$.contact.email').like('%@gmail.com'),
    (row) => text(row, '$.contact.email').endsWith('@gmail.com'));
  await check("whose last name doesn't end with 'son'",
    Rule.property('$.lastName').notLike('%son'),
    (row) => !text(row, '$.lastName').endsWith('son'));
  // regular expressions (POSIX): a match anywhere in the text, ^ and $ anchor it
  await check('with a Polish phone number',
    Rule.property('$.contact.phone').matches('^\\+48 '),
    (row) => text(row, '$.contact.phone').startsWith('+48 '));
  await check("whose first name starts with 'an', any case",
    Rule.property('$.firstName').matchesIgnoreCase('^an'),
    (row) => text(row, '$.firstName').toLowerCase().startsWith('an'));
});

test('numbers', async () => {
  await check('with more than 5000 loyalty points',
    Rule.property('$.account.loyaltyPoints').gt(5000),
    (row) => number(row, '$.account.loyaltyPoints') > 5000);
  // between includes both ends
  await check('180-190 cm tall',
    Rule.property('$.appearance.height.value').between(180, 190),
    (row) => number(row, '$.appearance.height.value') >= 180 && number(row, '$.appearance.height.value') <= 190);
  await check('with a negative balance',
    Rule.property('$.payment.balance').lt(0),
    (row) => number(row, '$.payment.balance') < 0);
  await check('whose last payment was at least 99.99',
    Rule.property('$.payment.lastPayment.amount').ge(99.99),
    (row) => number(row, '$.payment.lastPayment.amount') >= 99.99);
});

test('booleans', async () => {
  await check('with glasses',
    Rule.property('$.appearance.features.glasses').eq(true),
    (row) => value(row, '$.appearance.features.glasses') === true);
  await check('without the newsletter',
    Rule.property('$.account.newsletter').eq(false),
    (row) => value(row, '$.account.newsletter') === false);
});

test('dates', async () => {
  // the format of the dates in the data: yyyy-MM-ddTHH:mm:ss.SSSZ - so the texts compare like the dates
  await check('who signed in since June 2026',
    Rule.property('$.account.lastLoginAt').ge('2026-06-01T00:00:00.000Z'),
    (row) => text(row, '$.account.lastLoginAt') >= '2026-06-01T00:00:00.000Z');
  await check('registered before 2024',
    Rule.property('$.account.registeredAt').lt('2024-01-01T00:00:00.000Z'),
    (row) => text(row, '$.account.registeredAt') < '2024-01-01T00:00:00.000Z');
  // relative to now: @now, @now-2h, @now+1d (s, m, h, d, w); 104 weeks = 728 days
  // (checked with a day to spare: the server reads the dates in its own time zone)
  const twoYearsAgo = Date.now() - 727 * 24 * 3600 * 1000;
  await check('registered more than two years ago',
    Rule.property('$.account.registeredAt').lt('@now-104w'),
    (row) => Date.parse(text(row, '$.account.registeredAt')) < twoYearsAgo);
});

test('missing values', async () => {
  // exists: the property is in the data (a whole object here), whatever its value
  await check('with a company',
    Rule.property('$.company').exists(),
    (row) => value(row, '$.company') !== undefined);
  await check('without a company',
    Rule.property('$.company').notExists(),
    (row) => value(row, '$.company') === undefined);
  // empty: missing, null or an empty text
  await check('without a mobile number',
    Rule.property('$.contact.mobile').isEmpty(),
    (row) => !value(row, '$.contact.mobile'));
  await check('with an IBAN',
    Rule.property('$.payment.iban').isNotEmpty(),
    (row) => Boolean(value(row, '$.payment.iban')));
});

test('fields of the row', async () => {
  await check('not reserved',
    Rule.reserved().eq(false),
    (row) => !row.reserved);
  await check('without a tag',
    Rule.tagId().isNull(),
    (row) => row.tagId === null);
  await check('among the first 100 rows',
    Rule.id().between(1, 100),
    (row) => row.id >= 1 && row.id <= 100);
  // fields and properties mix freely
  await check('free VIPs',
    Rules.where(Rule.reserved().eq(false), Rule.property('$.account.type').eq('vip')),
    (row) => !row.reserved && text(row, '$.account.type') === 'vip');
});

test('nested rules', async () => {
  // from Poland or Germany, and (a VIP in debt, or not verified and working in IT)
  const vipInDebt = Rule.and(
    Rule.property('$.account.type').eq('vip'),
    Rule.property('$.payment.balance').lt(0));
  const notVerifiedInIt = Rule.and(
    Rule.property('$.company.industry').eq('it'),
    Rule.not(Rule.property('$.account.verified').eq(true)));
  const rules = Rules.where(
    Rule.property('$.address.country').in('PL', 'DE'),
    Rule.or(vipInDebt, notVerifiedInIt));

  await check('from PL or DE, and a VIP in debt or not verified in IT', rules, (row) =>
    ['PL', 'DE'].includes(text(row, '$.address.country'))
    && ((text(row, '$.account.type') === 'vip' && number(row, '$.payment.balance') < 0)
      || (text(row, '$.company.industry') === 'it' && value(row, '$.account.verified') !== true)));

  // the same in the API "rules" format, e.g. copied from the "API request" tab of the rich filter
  const sameRules = Rules.fromRules([
    ['$.address.country', 'in', ['PL', 'DE']],
    { or: [
      { and: [['$.account.type', '==', 'vip'], ['$.payment.balance', '<', 0]] },
      { and: [['$.company.industry', '==', 'it'], { '!': ['$.account.verified', '==', true] }] },
    ] },
  ]);
  expect(await users.count(sameRules)).toBe(await users.count(rules));
});

// ---- helpers

/** Prints how many users match, then checks that there are some and that each one found (up to 100) matches. */
async function check(description: string, rules: Rule | Rules, matches: (row: Row) => boolean): Promise<void> {
  const where = rules instanceof Rule ? Rules.where(rules) : rules;
  console.log(`${String(await users.count(where)).padStart(5)} users ${description}`);
  const { rows } = await users.find(where).limit(100).fetch();
  expect(rows.length, `No user ${description}`).toBeGreaterThan(0);
  for (const row of rows)
    expect(matches(row), `User ${row.id} found as ${description}: ${JSON.stringify(row.properties)}`).toBe(true);
}

/** The value of a property path such as $.payment.card.brand; undefined when it is missing. */
function value(row: Row, path: string): unknown {
  let result: unknown = row.properties;
  for (const key of path.slice(2).split('.'))
    result = result !== null && typeof result === 'object' ? (result as Record<string, unknown>)[key] : undefined;
  return result;
}

function text(row: Row, path: string): string {
  return String(value(row, path) ?? '');
}

function number(row: Row, path: string): number {
  return Number(value(row, path));
}
