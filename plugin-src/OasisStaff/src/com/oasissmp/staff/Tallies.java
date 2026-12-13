package com.oasissmp.staff;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ObjIntConsumer;
import java.util.function.ToIntFunction;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Statistic;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Score;
import org.bukkit.scoreboard.Scoreboard;

/**
 * What a player's play has added up to: their statistics, and their scores on
 * the main scoreboard's objectives that the game keeps from play, which are
 * all but dummy, trigger and read-only ones such as health. Recorded as the
 * player's play stops counting and put back as it starts again, so nothing
 * that reads them counts the play between. BACAP grants advancements from both.
 *
 * <p>The record is saved with the player.
 */
final class Tallies {

    private final NamespacedKey recordKey;
    private final NamespacedKey statisticsKey;
    private final NamespacedKey scoresKey;
    private final List<Counter> counters = new ArrayList<>();

    Tallies(Plugin plugin) {
        // Named from when only duty stopped play counting; renaming it would
        // lose the records of players on duty now.
        recordKey = new NamespacedKey(plugin, "off_duty_tallies");
        statisticsKey = new NamespacedKey(plugin, "statistics");
        scoresKey = new NamespacedKey(plugin, "scores");
        for (Statistic statistic : Registry.STATISTIC) {
            String id = statistic.getKey().asString();
            switch (statistic.getType()) {
                case UNTYPED -> counters.add(new Counter(id,
                        player -> player.getStatistic(statistic),
                        (player, value) -> player.setStatistic(statistic, value)));
                case BLOCK, ITEM -> {
                    boolean block = statistic.getType() == Statistic.Type.BLOCK;
                    for (Material material : Registry.MATERIAL) {
                        if (block ? material.isBlock() : material.isItem()) {
                            counters.add(new Counter(id + " " + material.getKey().asString(),
                                    player -> player.getStatistic(statistic, material),
                                    (player, value) -> player.setStatistic(statistic, material, value)));
                        }
                    }
                }
                case ENTITY -> {
                    for (EntityType type : Registry.ENTITY_TYPE) {
                        counters.add(new Counter(id + " " + type.getKey().asString(),
                                player -> player.getStatistic(statistic, type),
                                (player, value) -> player.setStatistic(statistic, type, value)));
                    }
                }
            }
        }
    }

    void record(Player player) {
        List<String> statistics = new ArrayList<>();
        for (Counter counter : counters) {
            int value = counter.get().applyAsInt(player);
            if (value != 0) {
                statistics.add(counter.id() + "=" + value);
            }
        }
        List<String> scores = new ArrayList<>();
        for (Objective objective : keptFromPlay(player)) {
            Score score = objective.getScoreFor(player);
            if (score.isScoreSet()) {
                scores.add(objective.getName() + "=" + score.getScore());
            }
        }
        PersistentDataContainer saved = player.getPersistentDataContainer();
        PersistentDataContainer record = saved.getAdapterContext().newPersistentDataContainer();
        // An empty list isn't stored: a missing one reads as empty.
        if (!statistics.isEmpty()) {
            record.set(statisticsKey, PersistentDataType.LIST.strings(), statistics);
        }
        if (!scores.isEmpty()) {
            record.set(scoresKey, PersistentDataType.LIST.strings(), scores);
        }
        saved.set(recordKey, PersistentDataType.TAG_CONTAINER, record);
    }

    boolean isRecorded(Player player) {
        return player.getPersistentDataContainer().has(recordKey);
    }

    /** Puts back the recorded tallies and drops the record. The player must have one. */
    void restore(Player player) {
        PersistentDataContainer saved = player.getPersistentDataContainer();
        PersistentDataContainer record = saved.get(recordKey, PersistentDataType.TAG_CONTAINER);
        Map<String, Integer> statistics = values(record, statisticsKey);
        Map<String, Integer> scores = values(record, scoresKey);
        for (Counter counter : counters) {
            int value = statistics.getOrDefault(counter.id(), 0);
            if (counter.get().applyAsInt(player) != value) {
                counter.set().accept(player, value);
            }
        }
        // After the statistics: setting one also sets the scores that track it.
        for (Objective objective : keptFromPlay(player)) {
            Score score = objective.getScoreFor(player);
            Integer value = scores.get(objective.getName());
            if (value != null) {
                score.setScore(value);
            } else if (score.isScoreSet()) {
                score.resetScore();
            }
        }
        saved.remove(recordKey);
    }

    private static List<Objective> keptFromPlay(Player player) {
        Scoreboard scoreboard = player.getServer().getScoreboardManager().getMainScoreboard();
        List<Objective> objectives = new ArrayList<>();
        for (Objective objective : scoreboard.getObjectives()) {
            Criteria criteria = objective.getTrackedCriteria();
            if (!criteria.getName().equals(Criteria.DUMMY.getName())
                    && !criteria.getName().equals(Criteria.TRIGGER.getName()) && !criteria.isReadOnly()) {
                objectives.add(objective);
            }
        }
        return objectives;
    }

    // Entries are "<id>=<value>"; ids hold no '='.
    private static Map<String, Integer> values(PersistentDataContainer record, NamespacedKey key) {
        Map<String, Integer> values = new HashMap<>();
        for (String entry : record.getOrDefault(key, PersistentDataType.LIST.strings(), List.of())) {
            int split = entry.lastIndexOf('=');
            values.put(entry.substring(0, split), Integer.parseInt(entry.substring(split + 1)));
        }
        return values;
    }

    private record Counter(String id, ToIntFunction<Player> get, ObjIntConsumer<Player> set) {
    }
}
