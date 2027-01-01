package local.gamebot;

import java.util.ArrayDeque;

/** Three-tick returns for each independent control head. */
final class DuelReturns {
    private static final int HORIZON = 3;
    record Step(String head, int headAction, String body, int bodyAction, double reward,
                String nextHead, String nextBody, boolean[] headMask, boolean[] bodyMask, boolean terminal) {}
    private final ArrayDeque<Step> pending = new ArrayDeque<>();
    void clear() { pending.clear(); }
    void add(Step step, TabularAgent agent) {
        pending.addLast(step);
        if (step.terminal()) while (!pending.isEmpty()) emit(agent);
        else if (pending.size() >= HORIZON) emit(agent);
    }
    private void emit(TabularAgent agent) {
        Step first = pending.getFirst(), last = first;
        double reward = 0, factor = 1; int ticks = 0;
        for (Step step : pending) {
            reward += factor * step.reward(); factor *= TabularAgent.discount(); ticks++; last = step;
            if (step.terminal() || ticks == HORIZON) break;
        }
        pending.removeFirst();
        agent.learn(first.head(), first.headAction(), reward, last.nextHead(), last.terminal(), last.headMask(), ticks);
        agent.learn(first.body(), first.bodyAction(), reward, last.nextBody(), last.terminal(), last.bodyMask(), ticks);
    }
}
