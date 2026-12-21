@RPGCharacter.ThreadSafe
public final class RPGCharacter {
    @interface ThreadSafe {}

    private static long lastIssuedId = 0L;

    private final String name;
    private final long id;

    // All mutable character state is guarded by this character's monitor.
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
            throw new IllegalArgumentException("name must be nonempty");
        }
        if (health < 1 || health > 100) {
            throw new IllegalArgumentException("health must be in 1..100");
        }
        if (attackPower < 0) {
            throw new IllegalArgumentException("attackPower must be nonnegative");
        }
        if (defense < 0) {
            throw new IllegalArgumentException("defense must be nonnegative");
        }

        this.name = name;
        this.health = health;
        this.attackPower = attackPower;
        this.defense = defense;
        this.level = 1;
        this.experience = 0L;

        synchronized (RPGCharacter.class) {
            if (lastIssuedId == Long.MAX_VALUE) {
                throw new IllegalStateException("Character ID space exhausted");
            }
            this.id = ++lastIssuedId;
        }
    }

    public EncounterResult attack(RPGCharacter other) {
        if (other == null) {
            throw new NullPointerException("other");
        }
        if (other == this) {
            throw new IllegalArgumentException("A character cannot attack itself");
        }

        RPGCharacter first = this.id < other.id ? this : other;
        RPGCharacter second = this.id < other.id ? other : this;

        synchronized (first) {
            synchronized (second) {
                return performEncounter(other);
            }
        }
    }

    private EncounterResult performEncounter(RPGCharacter other) {
        if (this.health == 0 || other.health == 0) {
            return new EncounterResult(
                    0,
                    false,
                    createSnapshot(this),
                    createSnapshot(other));
        }

        int rawDamage = this.attackPower - other.defense;
        if (rawDamage < 0) {
            rawDamage = 0;
        }

        int resultingHealth = rawDamage >= other.health
                ? 0
                : other.health - rawDamage;
        int appliedDamage = other.health - resultingHealth;
        boolean causedDeath = other.health > 0 && resultingHealth == 0;

        ProgressPlan rewardPlan = causedDeath ? planExperience(10L) : null;

        // No state is changed until all potentially failing reward arithmetic
        // has been checked.
        other.health = resultingHealth;
        if (rewardPlan != null) {
            applyProgressPlan(rewardPlan);
        }

        return new EncounterResult(
                appliedDamage,
                causedDeath,
                createSnapshot(this),
                createSnapshot(other));
    }

    public int heal() {
        synchronized (this) {
            if (health == 0) {
                return 0;
            }
            health = health >= 90 ? 100 : health + 10;
            return health;
        }
    }

    public void gainExperience(long amount) {
        if (amount < 0L) {
            throw new IllegalArgumentException("amount must be nonnegative");
        }

        synchronized (this) {
            if (health == 0) {
                throw new IllegalStateException("A dead character cannot gain experience");
            }
            ProgressPlan plan = planExperience(amount);
            applyProgressPlan(plan);
        }
    }

    public Snapshot snapshot() {
        synchronized (this) {
            return createSnapshot(this);
        }
    }

    private ProgressPlan planExperience(long amount) {
        long combinedRemainder = experience + (amount % 100L);
        long levelsGained = amount / 100L + combinedRemainder / 100L;
        long newExperience = combinedRemainder % 100L;

        long newLevel = (long) level + levelsGained;
        if (newLevel > Integer.MAX_VALUE) {
            throw new ArithmeticException("Level overflow");
        }
        if (levelsGained > ((long) Integer.MAX_VALUE - attackPower) / 2L) {
            throw new ArithmeticException("Attack power overflow");
        }
        if (levelsGained > (long) Integer.MAX_VALUE - defense) {
            throw new ArithmeticException("Defense overflow");
        }

        int newAttackPower = (int) (attackPower + levelsGained * 2L);
        int newDefense = (int) (defense + levelsGained);

        return new ProgressPlan(
                (int) newLevel,
                newExperience,
                newAttackPower,
                newDefense);
    }

    private void applyProgressPlan(ProgressPlan plan) {
        level = plan.level;
        experience = plan.experience;
        attackPower = plan.attackPower;
        defense = plan.defense;
    }

    private static Snapshot createSnapshot(RPGCharacter character) {
        return new Snapshot(
                character.name,
                character.id,
                character.health,
                character.attackPower,
                character.defense,
                character.level,
                character.experience,
                character.health > 0);
    }

    private static final class ProgressPlan {
        private final int level;
        private final long experience;
        private final int attackPower;
        private final int defense;

        private ProgressPlan(int level, long experience, int attackPower, int defense) {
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

        public String getName() {
            return name;
        }

        public long getId() {
            return id;
        }

        public int getHealth() {
            return health;
        }

        public int getAttackPower() {
            return attackPower;
        }

        public int getDefense() {
            return defense;
        }

        public int getLevel() {
            return level;
        }

        public long getExperience() {
            return experience;
        }

        public boolean isAlive() {
            return alive;
        }
    }

    public static final class EncounterResult {
        public final int damage;
        public final boolean causedDeath;
        public final Snapshot attackerSnapshot;
        public final Snapshot targetSnapshot;

        private EncounterResult(
                int damage,
                boolean causedDeath,
                Snapshot attackerSnapshot,
                Snapshot targetSnapshot) {
            this.damage = damage;
            this.causedDeath = causedDeath;
            this.attackerSnapshot = attackerSnapshot;
            this.targetSnapshot = targetSnapshot;
        }

        public int getDamage() {
            return damage;
        }

        public boolean causedDeath() {
            return causedDeath;
        }

        public boolean isCausedDeath() {
            return causedDeath;
        }

        public Snapshot getAttackerSnapshot() {
            return attackerSnapshot;
        }

        public Snapshot getTargetSnapshot() {
            return targetSnapshot;
        }
    }
}
