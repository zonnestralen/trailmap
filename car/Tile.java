package io.github.zonnestralen.car;

/** One tile on the car screen: what it shows and what it says when tapped. No Android classes, so plain Java tests can use it. */
public final class Tile {
    public static final int GREEN = 0xFF3DDC84, AMBER = 0xFFFFB340, RED = 0xFFFF3B5C, BLUE = 0xFF5AA9FF, GREY = 0xFF8E8E93;

    /** Letters and digits only. */
    public final String id;
    /** Under the picture. */
    public String title = "", sub = "";
    /** In the picture: one large value, a line above and a line below. */
    public String top = "", big = "", low = "";
    public int color = GREY;
    public String speech = "";
    /** An android.graphics.Bitmap to show instead of the drawn text, or null. */
    public Object picture;

    public Tile(String id) { this.id = id; }

    public static Tile problem(String title, String why) {
        Tile t = new Tile("problem");
        t.title = title;
        t.sub = why;
        t.big = "!";
        t.low = title;
        t.color = AMBER;
        t.speech = title + ". " + why;
        return t;
    }
}
