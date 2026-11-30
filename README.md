# Nexus Core

Telegram bot for personal finances and tasks: multi-currency accounts, reminders and notes. Several people can use one bot, each with their own data; new users are approved by an admin.

Java 21, Spring Boot 4, PostgreSQL. Deployed to an Ubuntu VPS by GitHub Actions on every push to `main`.

## Features

### Interface

- Bottom keyboard: **📋 Tasks**, **💰 Balance**, **➕ New task**, **📜 History**. Menus switch the keyboard to their actions and **⬅️ Back** returns to the main one.
- Command menu (`/` button): `/start`, `/tasks`, `/balance`, `/new`, `/history`.
- Rare actions (transfers, admin approvals) and the buttons of reminder notifications are inline.

### Tasks and reminders

- Notes without a date.
- One-time reminders, daily, weekly and monthly reminders (**➕ New task**).
- Monthly reminders keep their day: a reminder on the 31st fires on the last day of shorter months.
- Times can be written in English or Russian:

  | Input | Meaning |
  |---|---|
  | `18:30`, `9:05` | today, or tomorrow if the time has passed |
  | `25.12 10:00`, `25.12.2027 10:00` | a date |
  | `tomorrow 9:00`, `завтра 9:00`, `today 18:00` | a day word |
  | `fri 10:00`, `пт 10:00`, `monday 10:00` | the next such weekday |
  | `30m`, `2h`, `1d` (`30м`, `2ч`, `1д`) | from now |

- A notification has **+15m**, **+1h**, **+3h**, **Tomorrow 09:00**, **⏱ Later…** and **✅ Done**. After **Later…** the bot offers to repeat every 10 minutes, 30 minutes or 1 hour until Done.
- **Done** on a recurring reminder closes only the current occurrence; snoozing it does not move the regular schedule.
- The task list has **✅ Complete Task** to finish or remove a task (a recurring one with its whole series). `/done N` does the same by list number.
- Every reminder event (created, fired, snoozed, done, removed) is stored in `reminder_events`.

### Finances

- Accounts USD Cash, USD Card, EUR Cash, EUR Card for every user.
- Income and expenses with a comment; the account is picked from the keyboard.
- Transfers between accounts of the same currency (**🔁 Transfer** or `/transfer USD Cash -> USD Card 10 note`).
- Total balance in PLN at NBP rates. If NBP is down, the last known rate is used.
- Last 10 transactions in **📜 History**.

### Users

- The first message from an unknown person creates an access request. Admins get it with **Approve** and **Reject** buttons.
- Approved users get their own empty accounts; rejected users are blocked.
- `/users` lists users for admins.
- Admins get a message when the bot starts and when it stops. A start without a stop before it means the bot crashed and was restarted.

## Commands

| Command | Description |
|---|---|
| `/start` | main keyboard |
| `/tasks`, `/balance`, `/history`, `/new` | same as the keyboard buttons |
| `/repeat daily 09:00 Workout` | daily reminder |
| `/repeat weekly mon 10:00 Team sync` | weekly reminder |
| `/repeat monthly 15 12:00 Rent` | monthly reminder |
| `/done N` | complete task number N of the list |
| `/transfer FROM -> TO AMOUNT [note]` | transfer between accounts |
| `/users` | list of users (admins only) |

## Project structure

```
src/main/java/com/tsimafei/nexus_core/
  finance/    accounts, transactions, NBP rates
  reminder/   reminders, scheduling, time parsing, event log
  user/       users and access requests
  telegram/   the bot: keyboards, commands, notifications
src/main/java/db/migration/   Java migrations (V8)
src/main/resources/db/migration/   SQL migrations (V1–V7)
scripts/backup-db.sh          daily database backup
```

## Configuration

`.env` next to `docker-compose.yml` on the server (not in git):

```
BOT_USERNAME=your_bot_username
BOT_TOKEN=your_telegram_bot_token
AUTHORIZED_CHAT_ID=owner_telegram_id
```

`AUTHORIZED_CHAT_ID` is the Telegram id of the owner. Migration V8 makes this user the first admin and gives them all data created before users existed; the migration stops if it is not set. After that, access is managed through access requests.

The database runs in Docker with the credentials from `docker-compose.yml`. It is reachable only inside the Docker network.

## Deployment

`.github/workflows/deploy.yml` runs on every push to `main`:

1. **Test and Build** runs `./mvnw clean package` (tests on in-memory H2, then the jar) and uploads the jar.
2. **Deploy to VPS** copies the jar to the server, pulls the repository for `docker-compose.yml`, `Dockerfile` and scripts, and runs `docker compose up -d --build`. Only the app container is recreated; the database keeps running. Unused images are pruned.

The server does not build the project. If the copy fails, the running version stays as it is.

GitHub secrets: `SERVER_IP`, `SERVER_USER`, `SSH_PRIVATE_KEY`.

## Backups

`scripts/backup-db.sh` dumps the database to `~/backups/nexus_db_<date>.sql.gz`, rejects empty or broken dumps, and deletes backups older than 7 days. Cron on the server runs it every night:

```
30 2 * * * /home/ubuntu/nexus-core/scripts/backup-db.sh >> /home/ubuntu/backups/backup.log 2>&1
```

Restore into an empty database:

```bash
gunzip -c ~/backups/nexus_db_<date>.sql.gz | docker exec -i nexus-postgres psql -U postgres nexus_db
```

## Local development

```bash
# Tests (in-memory H2, no database needed)
./mvnw clean test
```

To run the bot locally, use a separate test bot from @BotFather and a local PostgreSQL with the settings from `src/main/resources/application.properties`. Put the bot settings in `.env.local` (keep it out of git):

```
BOT_USERNAME=test_bot_username
BOT_TOKEN=test_bot_token
AUTHORIZED_CHAT_ID=your_telegram_id
```

```bash
./mvnw spring-boot:run -Dspring-boot.run.arguments="--spring.config.import=optional:file:.env.local[.properties]"
```

Never run it with the production token: two instances polling one bot take each other's updates.

## Infrastructure

Oracle Cloud Always Free VPS (`VM.Standard.E2.1.Micro`, 1 OCPU, 1 GB RAM, 2 GB swap), Ubuntu 24.04. The bot uses Telegram long polling and only makes outbound requests, so the server needs no domain, certificate or open ports other than SSH. The app runs without a web server. Container logs are limited to 3 files of 10 MB.
