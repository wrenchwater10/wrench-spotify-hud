package com.wrench.spotifyhud.spotify;

import java.util.List;

/**
 * Ordered cues of one song. Immutable, so the render thread can read it without locking.
 */
public final class TimedLyrics {

	public static final double STALE_AFTER_SEC = 18.0;

	private final List<Cue> cues;

	public TimedLyrics(List<Cue> cues) {
		this.cues = List.copyOf(cues);
	}

	public List<Cue> cues() {
		return cues;
	}

	public boolean isEmpty() {
		return cues.isEmpty();
	}

	public int size() {
		return cues.size();
	}

	public Cue get(int index) {
		return cues.get(index);
	}

	/**
	 * Index of the last cue at or before {@code time}, or -1 before the first cue.
	 */
	public int lineAt(double time) {
		if (cues.isEmpty() || time < cues.get(0).time()) {
			return -1;
		}

		int low = 0;
		int high = cues.size() - 1;
		int found = -1;

		while (low <= high) {
			int mid = (low + high) >>> 1;
			if (cues.get(mid).time() <= time) {
				found = mid;
				low = mid + 1;
			} else {
				high = mid - 1;
			}
		}

		return found;
	}

	/**
	 * Text of cue {@code index} at {@code time}, blank once the cue is older than
	 * {@link #STALE_AFTER_SEC} so that long instrumental breaks clear the display instead of leaving a
	 * stale line.
	 */
	public String textAt(int index, double time) {
		if (index < 0 || index >= cues.size()) {
			return "";
		}

		Cue cue = cues.get(index);
		return (time - cue.time() > STALE_AFTER_SEC) ? "" : cue.text();
	}

	/** Time of the next cue after {@code index}, or {@code fallback} when there is none. */
	public double nextTime(int index, double fallback) {
		return (index + 1 >= 0 && index + 1 < cues.size()) ? cues.get(index + 1).time() : fallback;
	}
}
