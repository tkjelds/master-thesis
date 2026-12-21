@RPGCharacter.ThreadSafe
public final class RPGCharacter {
    @interface ThreadSafe {}

    private static final Object ID_LOCK = new Object();
    private static long lastId = 0;

    private final Object lock = new Object();
    private final String name;
    private final long id;

    private int health;
    private int attackPower;
    private int defense;
    private long level;
    private long experience;

    public RPGCharacter(String name, int health, int attackPower, int defense) {
        if (name == null) {
            throw new NullPointerException("name");
        }
        if (name.length() == 0) {
            throw new IllegalArgumentException("name must not be empty");
        }
        if (health < 1 || health > 100) {
            throw new IllegalArgumentException("health must be in 1..100");
        }
        if (attackPower < 0 || defense < 0) {
            throw new IllegalArgumentException("attributes must be nonnegative");
        }

        this.name = name;
        this.health = health;
        this.attackPower = attackPower;
        this.defense = defense;
        this.level = 1;
        this.experience = 0;

        synchronized (ID_LOCK) {
            if (lastId == 9223372036854775807L) {
                throw new IllegalStateException("character IDs exhausted");
            }
            this.id = ++lastId;
        }
    }

    public EncounterResult attack(RPGCharacter other) {
        if (other == null) {
            throw new NullPointerException("target");
        }
        if (other == this) {
            throw new IllegalArgumentException("cannot attack self");
        }

        RPGCharacter first = id < other.id ? this : other;
        RPGCharacter second = id < other.id ? other : this;

        synchronized (first.lock) {
            synchronized (second.lock) {
                int damage = 0;
                boolean causedDeath = false;

                if (health > 0 && other.health > 0) {
                    int potentialDamage = attackPower - other.defense;
                    if (potentialDamage > 0) {
                        damage = potentialDamage < other.health
                                ? potentialDamage : other.health;
                    }

                    causedDeath = damage == other.health;
                    Progression reward = causedDeath ? calculateProgression(10) : null;

                    other.health -= damage;
                    if (reward != null) {
                        applyProgression(reward);
                    }
                }

                return new EncounterResult(
                        damage, causedDeath, snapshotLocked(), other.snapshotLocked());
            }
        }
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
            throw new IllegalArgumentException("experience must be nonnegative");
        }
        synchronized (lock) {
            if (health == 0) {
                throw new IllegalStateException("dead characters cannot gain experience");
            }
            applyProgression(calculateProgression(amount));
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            return snapshotLocked();
        }
    }

    private Snapshot snapshotLocked() {
        return new Snapshot(name, id, health, attackPower, defense,
                level, experience, health > 0);
    }

    private Progression calculateProgression(long amount) {
        long remainder = experience + amount % 100;
        long levelsGained = amount / 100 + remainder / 100;
        long newExperience = remainder % 100;

        if (levelsGained > 9223372036854775807L - level
                || levelsGained > (2147483647L - attackPower) / 2
                || levelsGained > 2147483647L - defense) {
            throw new ArithmeticException("level or attribute overflow");
        }

        return new Progression(
                level + levelsGained,
                newExperience,
                (int) (attackPower + 2 * levelsGained),
                (int) (defense + levelsGained));
    }

    private void applyProgression(Progression progression) {
        level = progression.level;
        experience = progression.experience;
        attackPower = progression.attackPower;
        defense = progression.defense;
    }

    private static final class Progression {
        final long level;
        final long experience;
        final int attackPower;
        final int defense;

        Progression(long level, long experience, int attackPower, int defense) {
            this.level = level;
            this.experience = experience;
            this.attackPower = attackPower;
            this.defense = defense;
        }
    }

    public static final class Snapshot {
        public final String name;
        public final long id;
        public final int health;
        public final int attackPower;
        public final int defense;
        public final long level;
        public final long experience;
        public final boolean alive;

        private Snapshot(String name, long id, int health, int attackPower,
                         int defense, long level, long experience, boolean alive) {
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
        public final int damage;
        public final boolean causedDeath;
        public final Snapshot attacker;
        public final Snapshot target;

        private EncounterResult(int damage, boolean causedDeath,
                                Snapshot attacker, Snapshot target) {
            this.damage = damage;
            this.causedDeath = causedDeath;
            this.attacker = attacker;
            this.target = target;
        }
    }
}
