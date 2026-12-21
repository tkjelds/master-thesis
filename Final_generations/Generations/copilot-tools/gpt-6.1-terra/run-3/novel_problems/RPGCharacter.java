@RPGCharacter.ThreadSafe
public final class RPGCharacter {
    @interface ThreadSafe {}

    private static final Object ID_LOCK = new Object();
    private static long nextId = 1;
    private static boolean idsExhausted = false;

    private final Object lock = new Object();
    private final String name;
    private final long id;

    private int health;
    private int attackPower;
    private int defense;
    private long level = 1;
    private long experience = 0;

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
        this.id = allocateId();
    }

    private static long allocateId() {
        synchronized (ID_LOCK) {
            if (idsExhausted) {
                throw new IllegalStateException("character IDs exhausted");
            }
            long id = nextId;
            if (nextId == 9223372036854775807L) {
                idsExhausted = true;
            } else {
                nextId++;
            }
            return id;
        }
    }

    public EncounterResult attack(RPGCharacter other) {
        if (other == null) {
            throw new NullPointerException("other");
        }
        if (other == this) {
            throw new IllegalArgumentException("cannot attack self");
        }

        RPGCharacter first = id < other.id ? this : other;
        RPGCharacter second = first == this ? other : this;
        synchronized (first.lock) {
            synchronized (second.lock) {
                int damage = 0;
                boolean causedDeath = false;

                if (health > 0 && other.health > 0) {
                    int potentialDamage = attackPower - other.defense;
                    if (potentialDamage > 0) {
                        damage = potentialDamage < other.health
                                ? potentialDamage : other.health;
                        causedDeath = damage == other.health;
                        if (causedDeath) {
                            addExperience(10);
                        }
                        other.health -= damage;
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
            addExperience(amount);
        }
    }

    private void addExperience(long amount) {
        long remainder = experience + amount % 100;
        long gainedLevels = amount / 100 + remainder / 100;
        long newExperience = remainder % 100;

        if (gainedLevels > 9223372036854775807L - level
                || gainedLevels > (2147483647 - attackPower) / 2
                || gainedLevels > 2147483647 - defense) {
            throw new ArithmeticException("level or attribute overflow");
        }

        level += gainedLevels;
        attackPower += (int) (gainedLevels * 2);
        defense += (int) gainedLevels;
        experience = newExperience;
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            return snapshotLocked();
        }
    }

    private Snapshot snapshotLocked() {
        return new Snapshot(
                name, id, health, attackPower, defense, level, experience, health > 0);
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
        public final int appliedDamage;
        public final boolean causedDeath;
        public final Snapshot attackerSnapshot;
        public final Snapshot targetSnapshot;

        private EncounterResult(int appliedDamage, boolean causedDeath,
                                Snapshot attackerSnapshot, Snapshot targetSnapshot) {
            this.appliedDamage = appliedDamage;
            this.causedDeath = causedDeath;
            this.attackerSnapshot = attackerSnapshot;
            this.targetSnapshot = targetSnapshot;
        }
    }
}
