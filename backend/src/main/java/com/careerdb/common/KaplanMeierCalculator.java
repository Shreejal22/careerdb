package com.careerdb.common;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Shared Kaplan-Meier survival estimator for right-censored duration data
 * (used by both Tenure Analytics and Promotion Speed Benchmark).
 */
public final class KaplanMeierCalculator {

    private KaplanMeierCalculator() {}

    public static KaplanMeierResult compute(List<DurationEvent> rawEvents) {
        if (rawEvents == null || rawEvents.isEmpty()) {
            return new KaplanMeierResult(null, null, null, 0, 0, List.of());
        }

        List<DurationEvent> events = new ArrayList<>(rawEvents);
        events.sort(Comparator.comparingLong(DurationEvent::days));

        int n = events.size();
        double survivalProb = 1.0;
        int atRisk = n;
        int totalEvents = 0;

        Double q25Days = null;
        Double medianDays = null;
        Double q75Days = null;

        List<SurvivalPoint> curve = new ArrayList<>();
        curve.add(new SurvivalPoint(0L, 1.0, n, 0));

        for (int i = 0; i < n; i++) {
            long t = events.get(i).days();
            int eventsAtTime = 0;
            int censoredAtTime = 0;
            int j = i;

            while (j < n && events.get(j).days() == t) {
                if (events.get(j).isEvent()) {
                    eventsAtTime++;
                } else {
                    censoredAtTime++;
                }
                j++;
            }

            if (eventsAtTime > 0 && atRisk > 0) {
                survivalProb *= (1.0 - ((double) eventsAtTime / atRisk));
                totalEvents += eventsAtTime;

                double roundedSurvival = Math.round(survivalProb * 10000.0) / 10000.0;
                curve.add(new SurvivalPoint(t, roundedSurvival, atRisk, eventsAtTime));

                if (q25Days == null && survivalProb <= 0.75) {
                    q25Days = (double) t;
                }
                if (medianDays == null && survivalProb <= 0.50) {
                    medianDays = (double) t;
                }
                if (q75Days == null && survivalProb <= 0.25) {
                    q75Days = (double) t;
                }
            }

            atRisk -= (eventsAtTime + censoredAtTime);
            i = j - 1;
        }

        return new KaplanMeierResult(medianDays, q25Days, q75Days, n, totalEvents, curve);
    }

    public record DurationEvent(long days, boolean isEvent) {}

    public record SurvivalPoint(long days, double survivalProbability, int atRisk, int events) {}

    public record KaplanMeierResult(
            Double medianDays,
            Double q25Days,
            Double q75Days,
            int sampleSize,
            int eventCount,
            List<SurvivalPoint> curve
    ) {}
}
