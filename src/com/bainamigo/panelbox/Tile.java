package com.bainamigo.panelbox;

import android.content.Context;
import android.widget.LinearLayout;
import android.widget.TextView;

/** A dashboard card: title, big value, small caption and a sparkline. */
final class Tile extends LinearLayout {
    private final TextView value;
    private final TextView sub;
    private final GraphView graph;

    Tile(Context c, String name, int color, boolean autoScale) {
        super(c);
        setOrientation(VERTICAL);
        setBackground(Ui.box(c, Ui.CARD, 16));
        int p = Ui.dp(c, 12);
        setPadding(p, p, p, p);

        TextView title = Ui.label(c, name, 11, color, true);
        title.setLetterSpacing(0.12f);
        value = Ui.label(c, "\u2014", 30, Ui.TEXT, true);
        value.setSingleLine(true);
        sub = Ui.label(c, "", 11, Ui.DIM, false);
        sub.setSingleLine(true);
        graph = new GraphView(c, color, autoScale);

        addView(title);
        addView(value);
        addView(sub);
        addView(graph, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));
    }

    void set(String val, String caption, float graphValue) {
        value.setText(val);
        sub.setText(caption);
        graph.push(graphValue);
    }

    void off(String val) {
        value.setText(val);
        sub.setText("");
    }
}
