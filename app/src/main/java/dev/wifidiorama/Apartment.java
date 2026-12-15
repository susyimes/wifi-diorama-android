package dev.wifidiorama;

/** Cutaway apartment. One unit is one metre. */
final class Apartment {
    static final float TX = 3.37f, TZ = 4;

    static Shapes model(FloorPlan plan) {
        Shapes s = new Shapes();
        if (plan != null && plan.custom()) {
            plan.build(s);
            return s;
        }
        s.roundBox(5.5f, -.32f, 4, 11.50f, .23f, 8.50f, .18f, 0x76948F);
        s.roundBox(5.5f, -.16f, 4, 11.55f, .26f, 8.55f, .19f, 0xEAF0E8);
        s.box(5.5f, -.054f, 4, 11, .08f, 8, 0xC7B9A4);
        int[] wood = {0xE8CEAC, 0xE6C7A6, 0xE8CFB3, 0xEDD5B6, 0xEACDAB};
        for (int row = 0; row < 25; row++) {
            float x = 0;
            for (int i = 0; x < 11; i++) {
                float dx = Math.min(11 - x, (i == 0 ? 1.05f + row % 3 * .8f : 3.45f));
                if (dx > .012f)
                    s.box(
                            x + dx / 2,
                            -.011f,
                            row * .32f + .16f,
                            dx - .009f,
                            .022f,
                            .314f,
                            wood[(i + row * 3) % 5]);
                x += dx;
            }
        }
        for (int i = 0; i < 10; i++)
            for (int j = 0; j < 6; j++)
                s.box(
                        i * .6f + .3f,
                        -.006f,
                        j * .6f + .3f,
                        .59f,
                        .019f,
                        .59f,
                        (i + j) % 2 == 0 ? 0xD8D9CB : 0xDEDFD2);
        wall(s, 5.5f, -.09f, 11.32f, .18f, 2.12f);
        wall(s, -.09f, 4, .18f, 8.38f, 1.54f);
        wall(s, 11.09f, 4, .18f, 8.38f, .53f);
        wall(s, 5.5f, 8.09f, 11, .18f, .33f);
        wall(s, 6, .72f, .16f, 1.44f, 1.52f);
        wall(s, 6, 3.72f, .16f, 1.94f, 1.05f);
        wall(s, 6, 7, .16f, 2, .75f);
        wall(s, 1.91f, 3.6f, 3.82f, .15f, 1.08f);
        wall(s, 6.02f, 3.6f, .34f, .15f, 1.08f);
        wall(s, 9.35f, 3.6f, 3.30f, .15f, 1.08f);
        window(s, 2.8f, 2.85f);
        window(s, 8.98f, 2.9f);
        s.box(.014f, 1.06f, 5.32f, .05f, .76f, 1.32f, 0xFFFAEB);
        s.box(.048f, 1.06f, 5.32f, .026f, .62f, 1.18f, 0x79B7AC);
        for (int i = 0; i < 6; i++)
            s.box(.071f, 1.03f, 4.91f + i * .164f, .025f, .45f - i * .05f, .09f, 0xF1D694);
        Furnishings.build(s);
        s.roundBox(TX, .606f, TZ, .39f, .09f, .25f, .04f, 0x153C40);
        s.roundBox(TX, .65f, TZ, .37f, .021f, .23f, .045f, 0xFAFAE9);
        for (float dir : new float[] {-1, 1})
            s.rod(
                    TX + dir * .13f,
                    .63f,
                    TZ - .09f,
                    TX + dir * .2f,
                    .93f,
                    TZ - .09f,
                    .021f,
                    0x224A51);
        s.box(TX, .612f, TZ + .126f, .19f, .028f, .01f, 0x55FFBB);
        return s;
    }

    private static void wall(Shapes s, float x, float z, float w, float d, float h) {

        s.box(x, h * .5f, z, w, h, d, 0xF6F4EB);
        s.box(x, h + .02f, z, w + .012f, .04f, d + .012f, 0xA2BAB6);
        s.box(x, .052f, z, w + .037f, .1f, d + .037f, 0xCEBCA5);
    }

    private static void window(Shapes s, float x, float w) {
        s.box(x, 1.47f, .018f, w + .16f, 1.04f, .065f, 0xFFFFFB);
        s.box(x, 1.47f, .062f, w, .9f, .04f, 0xA8D7DD);
        s.box(x, 1.22f, .089f, w, .4f, .024f, 0xC0E4E3);
        for (int i = -1; i <= 1; i++)
            s.box(x + i * w * .25f, 1.47f, .11f, .055f, .94f, .06f, 0xF9FFFF);
        s.box(x, 1.0f, .14f, w + .21f, .077f, .29f, 0xE5C397);
    }
}
