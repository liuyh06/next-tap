package dev.local.predict;

import java.util.*;
import java.time.*;

final class Predictor {
    static final class Event {
        final int app;
        final long time;
        Event(int app, long time) { this.app = app; this.time = time; }
    }

    static final class Result {
        final int[] apps;
        final int baselineHits, neuralHits, trials;
        final boolean neural;
        Result(int[] apps, int baselineHits, int neuralHits, int trials, boolean neural) {
            this.apps = apps;
            this.baselineHits = baselineHits;
            this.neuralHits = neuralHits;
            this.trials = trials;
            this.neural = neural;
        }
    }

    private static final int HIDDEN = 16;
    private static final int CLOCK = 9;

    // Only used on the serial usage worker. A changed class mapping always invalidates the cache.
    private static List<String> trainedApps;
    private static Network trainedNetwork;
    private static long trainedAt;

    static Result predict(List<Event> events, List<String> packages, long now, boolean quick) {
        int classes = packages.size();
        if (classes == 0 || events.isEmpty()) return new Result(new int[0], 0, 0, 0, false);
        if (quick && now >= trainedAt && now - trainedAt < 900_000L && packages.equals(trainedApps)) {
            return score(events, classes, now, trainedNetwork, 0, 0, 0);
        }
        int split = events.size() * 4 / 5;
        int baselineHits = 0, neuralHits = 0, trials = 0;
        boolean useNeural = false;
        if (split >= 64 && classes > 4) {
            Network model = new Network(classes);
            model.train(events, split);
            Baseline reference = new Baseline(classes);
            for (int i = 0; i < events.size(); i++) {
                Event event = events.get(i);
                if (i >= split) {
                    long predictionTime = events.get(i-1).time;
                    baselineHits += contains(top(reference.score(predictionTime), 4), event.app) ? 1 : 0;
                    neuralHits += contains(top(model.score(features(events, i, predictionTime, classes)), 4),
                            event.app) ? 1 : 0;
                    trials++;
                }
                reference.accept(event);
            }
            useNeural = neuralHits > baselineHits;
        }
        Network network = null;
        if (useNeural) {
            network = new Network(classes);
            network.train(events, events.size());
        }
        trainedApps = new ArrayList<>(packages);
        trainedAt = now;
        trainedNetwork = network;
        return score(events, classes, now, network, baselineHits, neuralHits, trials);
    }

    private static Result score(List<Event> events, int classes, long now, Network network,
                                int baselineHits, int neuralHits, int trials) {
        float[] scores;
        if (network != null) {
            scores = network.score(features(events, events.size(), now, classes));
        } else {
            Baseline baseline = new Baseline(classes);
            for (Event event : events) baseline.accept(event);
            scores = baseline.score(now);
        }
        return new Result(top(scores, Math.min(10, classes)), baselineHits, neuralHits, trials, network != null);
    }

    private static boolean contains(int[] list, int app) {
        for (int item : list) if (item == app) return true;
        return false;
    }

    private static int[] top(float[] values, int count) {
        float[] scores = values.clone();
        int[] result = new int[count];
        for (int i = 0; i < count; i++) {
            int best = 0;
            for (int j = 1; j < scores.length; j++) if (scores[j] > scores[best]) best = j;
            result[i] = best;
            scores[best] = Float.NEGATIVE_INFINITY;
        }
        return result;
    }

    private static int hourBucket(long when) {
        return Instant.ofEpochMilli(when).atZone(ZoneId.systemDefault()).getHour() / 3;
    }

    private static int[] features(List<Event> events, int end, long when, int classes) {
        return new int[] {hourBucket(when), Instant.ofEpochMilli(when).atZone(ZoneId.systemDefault())
                .getDayOfWeek().getValue() + CLOCK - 1, end > 0 ? CLOCK + 7 + events.get(end-1).app : -1,
                end > 1 ? CLOCK + 7 + classes + events.get(end-2).app : -1};
    }

    private static final class Baseline {
        final int[] count;
        final int[][] clock, transitions;
        final long[] last;
        int previous = -1;

        Baseline(int classes) {
            count = new int[classes];
            clock = new int[8][classes];
            transitions = new int[classes][classes];
            last = new long[classes];
        }

        void accept(Event event) {
            count[event.app]++;
            clock[hourBucket(event.time)][event.app]++;
            last[event.app] = event.time;
            if (previous >= 0) transitions[previous][event.app]++;
            previous = event.app;
        }

        float[] score(long time) {
            float[] scores = new float[count.length];
            int hour = hourBucket(time);
            for (int i = 0; i < count.length; i++) {
                double recency = Math.exp(-Math.max(0, time-last[i]) / 21600000.0);
                scores[i] = (float) (Math.log1p(count[i]) + 1.1*Math.log1p(clock[hour][i]) + recency);
                if (previous >= 0) scores[i] += 1.4 * Math.log1p(transitions[previous][i]);
            }
            return scores;
        }
    }

    private static final class Network {
        final int classes;
        final float[][] input, output;
        final float[] bias;

        Network(int classes) {
            this.classes = classes;
            input = new float[CLOCK + 7 + classes*2][HIDDEN];
            output = new float[classes][HIDDEN];
            bias = new float[classes];
            Random random = new Random(112);
            for (float[][] weights : new float[][][] {input, output})
                for (float[] row : weights)
                    for (int i = 0; i < HIDDEN; i++) row[i] = (random.nextFloat()-.5f)*.18f;
        }

        float[] hidden(int[] features) {
            float[] values = new float[HIDDEN];
            for (int index : features)
                if (index >= 0) for (int i = 0; i < HIDDEN; i++) values[i] += input[index][i];
            for (int i = 0; i < HIDDEN; i++) values[i] = (float) Math.tanh(values[i]);
            return values;
        }

        float[] score(int[] features) { return output(hidden(features)); }

        float[] output(float[] values) {
            float[] scores = bias.clone();
            for (int j = 0; j < classes; j++)
                for (int i = 0; i < HIDDEN; i++) scores[j] += output[j][i]*values[i];
            return scores;
        }

        void train(List<Event> events, int limit) {
            for (int epoch = 0; epoch < 4; epoch++) {
                for (int index = 0; index < limit; index++) {
                    Event event = events.get(index);
                    long contextTime = index == 0 ? event.time : events.get(index-1).time;
                    step(features(events, index, contextTime, classes), event.app);
                }
            }
        }

        void step(int[] features, int answer) {
            float[] values = hidden(features), scores = output(values), gradient = new float[HIDDEN];
            float max = scores[0], sum = 0;
            for (float score : scores) max = Math.max(score, max);
            for (int j = 0; j < classes; j++) {
                scores[j] = (float) Math.exp(scores[j]-max);
                sum += scores[j];
            }
            for (int j = 0; j < classes; j++) {
                float delta = .035f*(scores[j]/sum - (j == answer ? 1 : 0));
                bias[j] -= delta;
                for (int i = 0; i < HIDDEN; i++) {
                    gradient[i] += delta*output[j][i];
                    output[j][i] -= delta*values[i];
                }
            }
            for (int index : features)
                if (index >= 0) for (int i = 0; i < HIDDEN; i++)
                    input[index][i] -= gradient[i]*(1-values[i]*values[i]);
        }
    }
}
