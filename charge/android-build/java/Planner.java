package io.github.zonnestralen.charge;

import java.util.Arrays;

/**
 * Decides on which of the coming nights to charge, and how much.
 * Pure Java (no Android classes) so it can be tested on a desktop JVM.
 *
 * Model: the battery level moves night by night. Each night the car can charge up to
 * maxHours x kW from the grid (Zonneplan picks the cheapest hours inside the plug-in window,
 * so a night's cost is the sum of its cheapest hours). Each commute day uses a fixed amount.
 * The battery must never drop below the reserve after a drive, and is never charged above the
 * charge limit. Energy still in the battery at the end of the horizon is credited at a
 * reference price (the median night), so the plan neither drains the car nor overfills it.
 * Solved exactly with dynamic programming over 0.1 kWh steps.
 */
public final class Planner {

    /** One plug-in window, e.g. Tue 21:00 to Wed 07:00. Prices are consumer prices in EUR/kWh incl. taxes. */
    public static final class Night {
        public String date;          // yyyy-MM-dd of the evening the window starts
        public int[] hour;           // local start hour of each usable hour, chronological
        public double[] p10, p50, p90;
        public boolean[] known;      // auction price (true) or forecast (false)
        public boolean commuteAfter; // the day after this night is a driving day
    }

    public static final class Input {
        public double capacity = 82.5, startKwh, preUseKwh, commuteKwh, reserveKwh, limitKwh;
        public double kw = 3.3, eff = 0.9, maxHours = 6;
        public double plugCost = 0.5;   // EUR: a charge night must beat waiting by at least this much (no tiny top-ups)
        public Night[] nights = new Night[0];
    }

    public static final class Result {
        public int n;
        public double[] grid, batt;               // kWh from the grid / into the battery per night
        public double[] cost10, cost50, cost90;   // EUR per night for that grid energy
        public double[] nightAvg10, nightAvg50, nightAvg90; // EUR/kWh of a full night's cheapest hours
        public double[] afterCharge, afterDrive;  // battery kWh in the morning / after the next day's drive
        public int[] from, to;                    // first and last+1 local hour of the expected charging hours (-1 if none)
        public boolean[] contiguous;
        public double startAfterPreUse;
        public double total10, total50, total90, totalGrid, totalBatt;
        public double baseline50;                 // same grid energy spread evenly over every night
        public double refPrice;
        public boolean shortfall;                 // even the plan can't keep the reserve
        public int shortfallNight = -1;
        public double tonightLow, tonightHigh;    // tonight's grid kWh if prices end up at p10 / p90
    }

    static final double STEP = 0.1;   // kWh per state
    static final double PENALTY = 50; // EUR per kWh below the reserve

    /** Cheapest-first order of a night's hours under one price scenario. */
    static int[] order(double[] price) {
        Integer[] idx = new Integer[price.length];
        for (int i = 0; i < idx.length; i++) idx[i] = i;
        Arrays.sort(idx, (a, b) -> Double.compare(price[a], price[b]) != 0 ? Double.compare(price[a], price[b]) : Integer.compare(a, b));
        int[] o = new int[idx.length];
        for (int i = 0; i < o.length; i++) o[i] = idx[i];
        return o;
    }

    /** Cost of taking `grid` kWh in the cheapest hours (whole hours of kw, the last one partly). */
    static double cost(double[] price, int[] ord, double grid, double kw) {
        double c = 0, left = grid;
        for (int i = 0; i < ord.length && left > 1e-9; i++) {
            double e = Math.min(kw, left);
            c += e * price[ord[i]];
            left -= e;
        }
        return c;
    }

    static double hoursAvailable(Night nt, Input in) {
        return Math.min(in.maxHours, nt.hour.length);
    }

    /** Runs the optimisation for one price scenario (0 = p10, 1 = p50, 2 = p90). Returns grid kWh per night. */
    static double[] solve(Input in, int scen, double ref) {
        int N = in.nights.length;
        int S = (int) Math.round(in.capacity / STEP);
        int limit = (int) Math.floor(Math.min(in.limitKwh, in.capacity) / STEP + 1e-9);
        double[][] V = new double[N + 1][S + 1];
        int[][] act = new int[N][S + 1]; // battery gain in steps
        for (int s = 0; s <= S; s++) V[N][s] = -s * STEP * ref / in.eff;
        double drive = in.commuteKwh;
        double reserve = in.reserveKwh;
        for (int n = N - 1; n >= 0; n--) {
            Night nt = in.nights[n];
            double[] pr = scen == 0 ? nt.p10 : scen == 2 ? nt.p90 : nt.p50;
            int[] ord = order(pr);
            double maxGrid = hoursAvailable(nt, in) * in.kw;
            int maxGain = (int) Math.floor(maxGrid * in.eff / STEP + 1e-9);
            int use = nt.commuteAfter ? (int) Math.round(drive / STEP) : 0;
            for (int s = 0; s <= S; s++) {
                double best = Double.POSITIVE_INFINITY;
                int bestG = 0;
                int room = Math.max(0, limit - s);
                int gMax = Math.min(maxGain, room);
                // Whole charging hours, plus "fill to the limit" (a partial last hour).
                int hours = (int) Math.ceil(hoursAvailable(nt, in) - 1e-9);
                for (int k = 0; k <= hours + 1; k++) {
                    int g = k > hours ? gMax : Math.min(gMax, (int) Math.floor(Math.min(k * in.kw, maxGrid) * in.eff / STEP + 1e-9));
                    if (k > 0 && k <= hours && g == 0) continue;
                    double c = cost(pr, ord, g * STEP / in.eff, in.kw);
                    int s2 = s + g - use;
                    double pen = 0;
                    if (nt.commuteAfter && s2 * STEP < reserve - 1e-9) pen = (reserve - s2 * STEP) * PENALTY;
                    if (s2 < 0) s2 = 0;
                    double v = c + pen + (g > 0 ? in.plugCost : 0) + V[n + 1][Math.min(S, s2)];
                    if (v < best - 1e-9 || (Math.abs(v - best) <= 1e-9 && g < bestG)) { best = v; bestG = g; }
                }
                V[n][s] = best;
                act[n][s] = bestG;
            }
        }
        double[] grid = new double[N];
        int s = start(in, S);
        for (int n = 0; n < N; n++) {
            int g = act[n][s];
            grid[n] = g * STEP / in.eff;
            int use = in.nights[n].commuteAfter ? (int) Math.round(drive / STEP) : 0;
            s = Math.max(0, Math.min(S, s + g - use));
        }
        return grid;
    }

    static int start(Input in, int S) {
        return Math.max(0, Math.min(S, (int) Math.round((in.startKwh - in.preUseKwh) / STEP)));
    }

    /** Average price per kWh of a full night's charge (maxHours of the cheapest hours). */
    static double nightAvg(Night nt, Input in, double[] pr) {
        double g = hoursAvailable(nt, in) * in.kw;
        return g <= 0 ? Double.NaN : cost(pr, order(pr), g, in.kw) / g;
    }

    public static Result plan(Input in) {
        int N = in.nights.length;
        Result r = new Result();
        r.n = N;
        r.grid = new double[N]; r.batt = new double[N];
        r.cost10 = new double[N]; r.cost50 = new double[N]; r.cost90 = new double[N];
        r.nightAvg10 = new double[N]; r.nightAvg50 = new double[N]; r.nightAvg90 = new double[N];
        r.afterCharge = new double[N]; r.afterDrive = new double[N];
        r.from = new int[N]; r.to = new int[N]; r.contiguous = new boolean[N];
        r.startAfterPreUse = in.startKwh - in.preUseKwh;
        if (N == 0) return r;

        double[] avgs = new double[N];
        for (int n = 0; n < N; n++) {
            Night nt = in.nights[n];
            r.nightAvg10[n] = nightAvg(nt, in, nt.p10);
            r.nightAvg50[n] = avgs[n] = nightAvg(nt, in, nt.p50);
            r.nightAvg90[n] = nightAvg(nt, in, nt.p90);
        }
        double[] sorted = avgs.clone();
        Arrays.sort(sorted);
        r.refPrice = N % 2 == 1 ? sorted[N / 2] : (sorted[N / 2 - 1] + sorted[N / 2]) / 2;

        double[] grid = solve(in, 1, r.refPrice);
        // Same question with the whole forecast at the low or high end of its band:
        // if tonight's answer stays the same, the advice is robust.
        r.tonightLow = solve(in, 0, r.refPrice)[0];
        r.tonightHigh = solve(in, 2, r.refPrice)[0];

        double s = Math.max(0, r.startAfterPreUse);
        for (int n = 0; n < N; n++) {
            Night nt = in.nights[n];
            r.grid[n] = grid[n];
            r.batt[n] = grid[n] * in.eff;
            r.cost10[n] = cost(nt.p10, order(nt.p10), grid[n], in.kw);
            r.cost50[n] = cost(nt.p50, order(nt.p50), grid[n], in.kw);
            r.cost90[n] = cost(nt.p90, order(nt.p90), grid[n], in.kw);
            s += r.batt[n];
            r.afterCharge[n] = s;
            if (nt.commuteAfter) s -= in.commuteKwh;
            if (nt.commuteAfter && s < in.reserveKwh - 0.05 && !r.shortfall) { r.shortfall = true; r.shortfallNight = n; }
            s = Math.max(0, s);
            r.afterDrive[n] = s;
            // Which hours Zonneplan is expected to use (cheapest by the central forecast).
            int hrs = (int) Math.ceil(grid[n] / in.kw - 1e-6);
            r.from[n] = -1; r.to[n] = -1;
            if (hrs > 0) {
                int[] ord = order(nt.p50);
                boolean[] use = new boolean[nt.hour.length];
                for (int i = 0; i < hrs && i < ord.length; i++) use[ord[i]] = true;
                int first = -1, last = -1, runs = 0;
                for (int i = 0; i < use.length; i++) if (use[i]) {
                    if (first < 0) first = i;
                    if (i == 0 || !use[i - 1]) runs++;
                    last = i;
                }
                r.from[n] = nt.hour[first];
                r.to[n] = (nt.hour[last] + 1) % 24;
                r.contiguous[n] = runs == 1;
            }
            r.total10 += r.cost10[n]; r.total50 += r.cost50[n]; r.total90 += r.cost90[n];
            r.totalGrid += grid[n]; r.totalBatt += r.batt[n];
        }
        if (r.startAfterPreUse < in.reserveKwh - 0.05 && !r.shortfall) { r.shortfall = true; r.shortfallNight = -1; }
        // Baseline: the same energy, but plugged in every night: an equal share each night,
        // and where a night can't take its share (a short night in progress), the rest is spread over the others.
        double[] room = new double[N], take = new double[N];
        for (int n = 0; n < N; n++) room[n] = hoursAvailable(in.nights[n], in) * in.kw;
        double left = r.totalGrid;
        for (int pass = 0; pass < N && left > 1e-6; pass++) {
            int open = 0;
            for (int n = 0; n < N; n++) if (room[n] - take[n] > 1e-6) open++;
            if (open == 0) break;
            double share = left / open;
            for (int n = 0; n < N; n++) {
                double add = Math.min(share, room[n] - take[n]);
                if (add > 1e-6) { take[n] += add; left -= add; }
            }
        }
        for (int n = 0; n < N; n++) {
            Night nt = in.nights[n];
            r.baseline50 += cost(nt.p50, order(nt.p50), take[n], in.kw);
        }
        if (left > 1e-6) r.baseline50 = r.total50; // can't spread it, no comparison
        return r;
    }
}
