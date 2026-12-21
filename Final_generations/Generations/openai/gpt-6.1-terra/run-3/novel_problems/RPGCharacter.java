@RPGCharacter.ThreadSafe
public final class RPGCharacter {
    @interface ThreadSafe {}

    private static final Object ID_LOCK = new Object();
    private static long nextId = 1;

    private final Object lock = new Object();
    private final String name;
    private final long id;

    private int health;
    private int attackPower;
    private int defense;
    private int level;
    private long experience;

    public RPGCharacter(String name, int health, int attackPower, int defense) {
        if (name == null) {
            throw new NullPointerException("name");
        }
        if (name.length() == 0) {
            throw new IllegalArgumentException("Name must not be empty");
        }
        if (health < 1 || health > 100) {
            throw new IllegalArgumentException("Health must be in 1..100");
        }
        if (attackPower < 0 || defense < 0) {
            throw new IllegalArgumentException("Stats must be nonnegative");
        }

        this.name = name;
        this.health = health;
        this.attackPower = attackPower;
        this.defense = defense;
        this.level = 1;
        this.experience = 0;
        this.id = allocateId();
    }

    private static long allocateId() {
        synchronized (ID_LOCK) {
            if (nextId == 0) {
                throw new IllegalStateException("Character IDs exhausted");
            }
            long allocated = nextId;
            nextId = allocated == Long.MAX_VALUE ? 0 : allocated + 1;
            return allocated;
        }
    }

    public EncounterResult attack(RPGCharacter other) {
        if (other == null) {
            throw new NullPointerException("target");
        }
        if (other == this) {
            throw new IllegalArgumentException("A character cannot attack itself");
        }

        RPGCharacter first = id < other.id ? this : other;
        RPGCharacter second = first == this ? other : this;

        synchronized (first.lock) {
            synchronized (second.lock) {
                return attackLocked(other);
            }
        }
    }

    // Both characters' locks must be held.
    private EncounterResult attackLocked(RPGCharacter other) {
        int appliedDamage = 0;
        boolean causedDeath = false;

        if (health > 0 && other.health > 0) {
            int possibleDamage = attackPower > other.defense
                    ? attackPower - other.defense
                    : 0;
            appliedDamage = possibleDamage < other.health
                    ? possibleDamage
                    : other.health;
            causedDeath = appliedDamage == other.health;

            // Validate the entire reward before committing any damage.
            LevelUpdate reward = causedDeath ? calculateUpdate(10) : null;

            other.health -= appliedDamage;
            if (reward != null) {
                applyUpdate(reward);
            }
        }

        return new EncounterResult(
                appliedDamage,
                causedDeath,
                snapshotLocked(),
                other.snapshotLocked());
    }

    public int heal() {
        synchronized (lock) {
            if (health > 0) {
                health = health > 90 ? 100 : health + 10;
            }
            return health;
        }
    }

    public void gainExperience(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("Experience must be nonnegative");
        }
        synchronized (lock) {
            if (health == 0) {
                throw new IllegalStateException("A dead character cannot gain experience");
            }
            LevelUpdate update = calculateUpdate(amount);
            applyUpdate(update);
        }
    }

    // The character's lock must be held. No state is changed on failure.
    private LevelUpdate calculateUpdate(long amount) {
        long levelsGained = amount / 100;
        long remainder = amount % 100 + experience;
        if (remainder >= 100) {
            levelsGained++;
            remainder -= 100;
        }

        if (levelsGained > (long) Integer.MAX_VALUE - level
                || levelsGained > ((long) Integer.MAX_VALUE - attackPower) / 2
                || levelsGained > (long) Integer.MAX_VALUE - defense) {
            throw new ArithmeticException("Level or stat overflow");
        }

        return new LevelUpdate(
                (int) (level + levelsGained),
                (int) (attackPower + levelsGained * 2),
                (int) (defense + levelsGained),
                remainder);
    }

    // The character's lock must be held.
    private void applyUpdate(LevelUpdate update) {
        level = update.level;
        attackPower = update.attackPower;
        defense = update.defense;
        experience = update.experience;
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            return snapshotLocked();
        }
    }

    // The character's lock must be held.
    private Snapshot snapshotLocked() {
        return new Snapshot(
                name, id, health, attackPower, defense, level, experience, health > 0);
    }

    private static final class LevelUpdate {
        final int level;
        final int attackPower;
        final int defense;
        final long experience;

        LevelUpdate(int level, int attackPower, int defense, long experience) {
            this.level = level;
            this.attackPower = attackPower;
            this.defense = defense;
            this.experience = experience;
        }
    }

    public static final class Snapshot {
        public final String name;
        public final long id;
        public final int health;
        public final int attackPower;
        public final int defense;
        public final int level;
        public final long experience;
        public final boolean alive;

        private Snapshot(
                String name,
                long id,
                int health,
                int attackPower,
                int defense,
                int level,
                long experience,
                boolean alive) {
            this.name = name;
            this.id = id;
            this.health = health;
            this.attackPower = attackPower;
            this.defense = defense;
            this.level = level;
            this.experience = experience;
            this.alive = alive;
        }
    }

    public static final class EncounterResult {
        public final int appliedDamage;
        public final boolean causedDeath;
        public final Snapshot attackerSnapshot;
        public final Snapshot targetSnapshot;

        private EncounterResult(
                int appliedDamage,
                boolean causedDeath,
                Snapshot attackerSnapshot,
                Snapshot targetSnapshot) {
            this.appliedDamage = appliedDamage;
            this.causedDeath = causedDeath;
            this.attackerSnapshot = attackerSnapshot;
            this.targetSnapshot = targetSnapshot;
        }
    }
}
