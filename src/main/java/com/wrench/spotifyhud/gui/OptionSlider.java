package com.wrench.spotifyhud.gui;

import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.network.chat.Component;

import java.util.function.DoubleConsumer;

/** A vanilla slider that shows its value and reports it rounded to the given step. */
public final class OptionSlider extends AbstractSliderButton {

	private final String label;
	private final double min;
	private final double max;
	private final double step;
	private final boolean integer;
	private final DoubleConsumer setter;

	public OptionSlider(int x, int y, int width, int height, String label, double min, double max, double value,
			double step, DoubleConsumer setter) {
		super(x, y, width, height, Component.literal(label), normalise(value, min, max));
		this.label = label;
		this.min = min;
		this.max = max;
		this.step = step;
		this.integer = step >= 1.0;
		this.setter = setter;
		updateMessage();
	}

	private static double normalise(double value, double min, double max) {
		if (max <= min) {
			return 0.0;
		}
		return Math.max(0.0, Math.min(1.0, (value - min) / (max - min)));
	}

	/** The value the slider stands for, after rounding to the step. */
	public double actual() {
		double raw = min + (max - min) * this.value;

		if (step > 0.0) {
			raw = Math.round(raw / step) * step;
		}

		return Math.max(min, Math.min(max, raw));
	}

	@Override
	protected void updateMessage() {
		setMessage(Component.literal(label + ": " + format(actual())));
	}

	@Override
	protected void applyValue() {
		setter.accept(actual());
	}

	private String format(double value) {
		if (integer) {
			return Long.toString(Math.round(value));
		}

		String text = String.format(java.util.Locale.ROOT, "%.2f", value).replaceAll("0$", "");
		return text.endsWith(".") ? text + "0" : text;
	}

	public void refresh(double value) {
		this.value = normalise(value, min, max);
		updateMessage();
	}
}
