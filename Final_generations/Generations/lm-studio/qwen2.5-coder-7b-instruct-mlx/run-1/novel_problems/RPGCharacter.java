@RPGCharacter.ThreadSafe
class RPGCharacter {
    @interface ThreadSafe {}

    private final String name;
    private long id;
    private int health;
    private int attackPower;
    private int defense;
    private int level;
    private long experience;
    private boolean alive;

    public RPGCharacter(String name, int health, int attackPower, int defense) {
        if (name == null || name.isEmpty() || health < 1 || health > 100 || attackPower < 0 || defense < 0) {
            throw new IllegalArgumentException("Invalid input");
        }
        this.name = name;
        this.id = generateUniqueId();
        this.health = health;
        this.attackPower = attackPower;
        this.defense = defense;
        this.level = 1;
        this.experience = 0;
        this.alive = true;
    }

    private synchronized long generateUniqueId() {
        // Simulate a unique id generation mechanism
        return System.currentTimeMillis();
    }

    public Encounter attack(RPGCharacter other) {
        if (other == null || this == other) {
            throw new IllegalArgumentException("Invalid input");
        }

        synchronized (this) {
            if (!alive || !other.alive) {
                return new Encounter(this, other, 0, false);
            }

            int damage = Math.max(0, attackPower - other.defense);

            synchronized (other) {
                if (!other.alive) {
                    return new Encounter(this, other, 0, false);
                }

                int initialHealth = other.health;
                other.health -= damage;

                if (other.health < 0) {
                    other.health = 0;
                    gainExperience(10);
                }

                return new Encounter(this, other, initialHealth - other.health, true);
            }
        }
    }

    private synchronized void gainExperience(long amount) {
        if (!alive) {
            throw new IllegalStateException("Character is dead");
        }

        experience += amount;

        while (experience >= 100) {
            level++;
            experience -= 100;
            attackPower += 2;
            defense += 1;
        }
    }

    public synchronized int heal() {
        if (!alive) {
            return 0;
        }

        health = Math.min(100, health + 10);
        return health;
    }

    public synchronized CharacterSnapshot snapshot() {
        return new CharacterSnapshot(name, id, health, attackPower, defense, level, experience, alive);
    }

    private class CharacterSnapshot {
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

        @Override
        public String toString() {
            return "CharacterSnapshot{" +
                    "name='" + name + '\'' +
                    ", id=" + id +
                    ", health=" + health +
                    ", attackPower=" + attackPower +
                    ", defense=" + defense +
                    ", level=" + level +
                    ", experience=" + experience +
                    ", alive=" + alive +
                    '}';
        }
    }

    private class Encounter {
        private final RPGCharacter attacker;
        private final RPGCharacter target;
        private final int damage;
        private final boolean isDeath;

        public Encounter(RPGCharacter attacker, RPGCharacter target, int damage, boolean isDeath) {
            this.attacker = attacker;
            this.target = target;
            this.damage = damage;
            this.isDeath = isDeath;
        }

        public RPGCharacter getAttacker() {
            return attacker;
        }

        public RPGCharacter getTarget() {
            return target;
        }

        public int getDamage() {
            return damage;
        }

        public boolean isDeath() {
            return isDeath;
        }
    }
}
