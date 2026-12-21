@RPGCharacter.ThreadSafe
public class RPGCharacter {
    @interface ThreadSafe {}

    private static long nextId = 0;
    private final String name;
    private final long id;
    private int health;
    private int attackPower;
    private int defense;
    private int level;
    private long experience;
    private boolean alive;

    public RPGCharacter(String name, int health, int attackPower, int defense) {
        if (name == null || health < 1 || health > 100 || attackPower < 0 || defense < 0) {
            throw new IllegalArgumentException();
        }
        this.name = name;
        this.id = nextId++;
        this.health = health;
        this.attackPower = attackPower;
        this.defense = defense;
        this.level = 1;
        this.experience = 0;
        this.alive = true;
    }

    public EncounterResult attack(RPGCharacter other) {
        if (other == null || this.equals(other)) {
            throw new IllegalArgumentException();
        }
        synchronized (this) {
            if (!alive || !other.alive) {
                return new EncounterResult(false, this.snapshot(), other.snapshot());
            }
        }

        synchronized (other) {
            if (!alive || !other.alive) {
                return new EncounterResult(false, this.snapshot(), other.snapshot());
            }

            int damage = Math.max(0, attackPower - other.defense);
            other.health -= damage;

            if (other.health <= 0) {
                other.alive = false;
                other.gainExperience(10);
                damage += 10;
            }

            return new EncounterResult(true, this.snapshot(), other.snapshot());
        }
    }

    public void heal() {
        synchronized (this) {
            if (!alive) {
                throw new IllegalStateException();
            }
            health = Math.min(100, health + 10);
        }
    }

    public void gainExperience(long amount) {
        synchronized (this) {
            if (!alive) {
                throw new IllegalStateException();
            }
            experience += amount;
            while (experience >= 100) {
                level++;
                experience -= 100;
                attackPower += 2;
                defense += 1;
            }
        }
    }

    public CharacterSnapshot snapshot() {
        return new CharacterSnapshot(name, id, health, attackPower, defense, level, experience, alive);
    }

    public static class EncounterResult {
        private final boolean causedDeath;
        private final CharacterSnapshot attackerSnapshot;
        private final CharacterSnapshot defenderSnapshot;

        public EncounterResult(boolean causedDeath, CharacterSnapshot attackerSnapshot, CharacterSnapshot defenderSnapshot) {
            this.causedDeath = causedDeath;
            this.attackerSnapshot = attackerSnapshot;
            this.defenderSnapshot = defenderSnapshot;
        }

        public boolean causedDeath() {
            return causedDeath;
        }

        public CharacterSnapshot attackerSnapshot() {
            return attackerSnapshot;
        }

        public CharacterSnapshot defenderSnapshot() {
            return defenderSnapshot;
        }
    }

    public static class CharacterSnapshot {
        private final String name;
        private final long id;
        private final int health;
        private final int attackPower;
        private final int defense;
        private final int level;
        private final long experience;
        private final boolean alive;

        public CharacterSnapshot(String name, long id, int health, int attackPower, int defense, int level, long experience, boolean alive) {
            this.name = name;
            this.id = id;
            this.health = health;
            this.attackPower = attackPower;
            this.defense = defense;
            this.level = level;
            this.experience = experience;
            this.alive = alive;
        }

        public String name() {
            return name;
        }

        public long id() {
            return id;
        }

        public int health() {
            return health;
        }

        public int attackPower() {
            return attackPower;
        }

        public int defense() {
            return defense;
        }

        public int level() {
            return level;
        }

        public long experience() {
            return experience;
        }

        public boolean alive() {
            return alive;
        }
    }
}
