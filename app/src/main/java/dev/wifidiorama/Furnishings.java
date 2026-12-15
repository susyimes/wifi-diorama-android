package dev.wifidiorama;

/** Static, metre-scale contents of the example apartment. Y is up. */
final class Furnishings {
    private Furnishings() {}

    private static final int OAK = 0xD49D69, ASH = 0xE9BB87, WALNUT = 0x96613D;
    private static final int LINEN = 0xFFF2D9, MILK = 0xFFF9EA, INK = 0x314857;
    private static final int MOSS = 0x4E9587, MINT = 0xA4D5B6, TEAL = 0x2E756D;
    private static final int SAFFRON = 0xF5AA3E, CLAY = 0xD97752, BRASS = 0xDDA958;
    private static final int[] SPINES = {
        0x447E77, 0xF1CD8F, 0xD97455, 0xF5E5BC, 0x4A617E, 0x93BFB1, 0xE69C51
    };

    static void build(Shapes s) {
        kitchen(s);
        lounge(s);
        studio(s);
        bedroom(s);
    }

    private static void kitchen(Shapes s) {
        // Tall fridge, warm oak cupboards and a pale stone worktop.
        s.shadow(2.46f, .60f, 2.83f, .76f, .23f);
        s.roundBox(.69f, .92f, .59f, .88f, 1.84f, .81f, .08f, 0xAECBBF);
        s.roundBox(.69f, .365f, 1.005f, .86f, .59f, .095f, .04f, 0xD0E4D8);
        s.roundBox(.69f, 1.251f, 1.005f, .86f, 1.125f, .095f, .04f, 0xD0E4D8);
        s.box(1.00f, 1.21f, 1.077f, .046f, .57f, .055f, INK);
        s.box(.69f, .562f, 1.077f, .52f, .044f, .055f, INK);
        s.box(.57f, 1.39f, 1.062f, .27f, .34f, .025f, LINEN);
        s.ellipsoid(.57f, 1.53f, 1.082f, .055f, .055f, .024f, CLAY);
        s.box(2.936f, .421f, .56f, 3.514f, .842f, .676f, WALNUT);
        for (int i = 0; i < 5; i++) {
            float x = 1.536f + .7f * i;
            s.box(x, .466f, .92f, .682f, .764f, .07f, (i & 1) == 0 ? ASH : 0xDEAE79);
            s.box(x, .76f, .97f, .265f, .033f, .048f, WALNUT);
        }
        s.roundBox(2.94f, .894f, .604f, 3.595f, .092f, .80f, .05f, MILK);
        // Sink, tap and drainer.
        s.roundBox(2.00f, .951f, .635f, .91f, .023f, .535f, .078f, 0xA3B8BB);
        s.roundBox(2.00f, .966f, .635f, .79f, .011f, .44f, .063f, 0x57737D);
        s.roundBox(2.00f, .975f, .635f, .706f, .011f, .35f, .045f, 0x809EA2);
        s.cylinder(2.00f, 1.112f, .335f, .035f, .343f, INK);
        s.rod(2.00f, 1.263f, .335f, 2.00f, 1.263f, .56f, .035f, INK);
        s.cylinder(2.00f, 1.217f, .56f, .035f, .132f, INK);
        // Three induction rings, plus an oven below.
        s.roundBox(3.69f, .957f, .595f, 1.032f, .035f, .644f, .048f, INK);
        for (int i = 0; i < 3; i++) {
            float x = i == 0 ? 3.45f : 3.93f;
            float z = i == 0 ? .60f : i == 1 ? .455f : .745f;
            float r = i == 0 ? .208f : .119f;
            s.cylinder(x, .983f, z, r, .02f, 0x95A6A3);
            s.cylinder(x, .997f, z, r - .035f, .012f, 0x364953);
        }
        // Enamel casserole, with its two grip handles and a knob on the lid.
        s.cylinder(3.45f, 1.123f, .60f, .193f, .235f, CLAY);
        s.box(3.45f, 1.164f, .60f, .533f, .049f, .098f, WALNUT);
        s.cylinder(3.45f, 1.257f, .60f, .213f, .048f, SAFFRON);
        s.cylinder(3.45f, 1.304f, .60f, .062f, .052f, INK);
        for (int i = 0; i < 2; i++) {
            float x = 4.332f + i * .194f;
            float h = .259f + i * .081f;
            int color = i == 0 ? 0x749352 : TEAL;
            s.cylinder(x, .94f + h / 2f, .386f, .089f, h, color);
            s.cylinder(x, .986f + h, .386f, .039f, .108f, color);
            s.cylinder(x, 1.049f + h, .386f, .044f, .036f, BRASS);
        }
        s.box(3.635f, .407f, .968f, .608f, .472f, .045f, INK);
        s.box(3.635f, .415f, .998f, .504f, .333f, .026f, 0x536C71);
        s.roundBox(2.793f, .962f, .657f, .497f, .045f, .407f, .068f, OAK);
        s.cylinder(2.793f, 1.049f, .657f, .137f, .13f, CLAY);
        s.cylinder(2.793f, 1.125f, .657f, .149f, .033f, LINEN);

        // Family table. Leave the right end open to the corridor.
        s.shadow(2.60f, 2.29f, 1.53f, 1.08f, .21f);
        legs(s, 2.6f, 2.28f, 1.64f, .66f, .736f, .094f, WALNUT);
        s.roundBox(2.6f, .779f, 2.28f, 2.038f, .087f, .946f, .165f, 0xF1C68D);
        for (float x : new float[] {2.09f, 3.11f}) {
            for (int side : new int[] {-1, 1}) {
                float z = 2.28f + side * .682f;
                s.shadow(x, z, .51f, .432f, .164f);
                legs(s, x, z, .424f, .39f, .447f, .066f, WALNUT);
                s.roundBox(x, .468f, z, .621f, .101f, .558f, .111f, TEAL);
                s.roundBox(x, .675f, z + side * .25f, .614f, .454f, .106f, .045f, MOSS);
                float plateZ = 2.28f + side * .244f;
                s.cylinder(x, .843f, plateZ, .164f, .038f, MILK);
                s.cylinder(x, .866f, plateZ, .108f, .014f, 0xF2DDC3);
            }
        }
        s.ellipsoid(2.6f, .876f, 2.28f, .227f, .094f, .197f, 0x539380);
        s.ellipsoid(2.5f, .994f, 2.284f, .101f, .101f, .101f, SAFFRON);
        s.ellipsoid(2.677f, .994f, 2.21f, .10f, .098f, .10f, CLAY);
        s.ellipsoid(2.63f, 1.008f, 2.373f, .098f, .104f, .098f, 0xB1C452);
        floorPlant(s, .69f, 2.91f, .78f);
    }

    private static void lounge(Shapes s) {
        // All floor textiles stay below 25 mm for the tracking overlay.
        s.roundBox(2.31f, .006f, 5.82f, 3.515f, .012f, 2.56f, .28f, 0xCD8A52);
        s.roundBox(2.31f, .015f, 5.82f, 3.415f, .009f, 2.46f, .24f, 0xF4DBB5);
        for (int i = 0; i < 2; i++) {
            for (int direction : new int[] {-1, 1}) {
                s.box(
                        2.31f + direction * (1.50f - i * .096f),
                        .021f,
                        5.82f,
                        i == 0 ? .057f : .032f,
                        .003f,
                        2.16f,
                        0xD99764);
            }
        }

        // Console top at y=.56; the router is placed by the main scene at x=3.37.
        s.shadow(2.30f, 4.00f, 1.64f, .507f, .212f);
        s.box(2.30f, .109f, 4.00f, 2.353f, .218f, .384f, WALNUT);
        s.roundBox(2.30f, .332f, 4.00f, 2.642f, .456f, .541f, .052f, OAK);
        for (int i = 0; i < 4; i++) {
            s.box(
                    1.34f + i * .64f,
                    .326f,
                    4.274f,
                    .617f,
                    .308f,
                    .035f,
                    i == 1 || i == 2 ? 0x664937 : ASH);
        }
        s.box(1.983f, .259f, 4.31f, .468f, .086f, .095f, INK);
        s.box(2.618f, .259f, 4.31f, .437f, .086f, .095f, LINEN);
        s.roundBox(2.088f, .593f, 4.00f, .817f, .066f, .312f, .044f, INK);
        s.box(2.088f, .723f, 4.00f, .21f, .196f, .115f, INK);
        s.roundBox(2.088f, 1.26f, 4.00f, 1.94f, 1.07f, .103f, .036f, 0x1D3442);
        s.box(2.088f, 1.26f, 4.061f, 1.859f, .975f, .025f, 0x356680);
        // Minimal dusk landscape, on the glass rather than a loaded texture.
        s.ellipsoid(2.559f, 1.447f, 4.072f, .145f, .145f, .012f, 0xFFB566);
        s.ellipsoid(1.794f, 1.052f, 4.077f, .592f, .242f, .013f, 0x77ADB5);
        s.ellipsoid(2.461f, .997f, 4.082f, .532f, .157f, .018f, 0x5D909B);
        s.box(2.088f, .922f, 4.095f, 1.851f, .282f, .028f, 0x224C60);
        for (int i = 0; i < 3; i++) {
            s.box(2.56f, 1.015f - i * .07f, 4.116f, .259f - .063f * i, .023f, .015f, 0xF3AD6C);
        }
        // Slim stripe in the lower bezel.
        s.box(2.088f, .746f, 4.057f, .169f, .014f, .016f, 0x8ABEB6);

        // Three-seat upholstered sofa with an oak plinth.
        s.shadow(2.229f, 7.114f, 1.947f, .846f, .253f);
        s.roundBox(2.229f, .107f, 7.138f, 2.863f, .178f, .903f, .095f, WALNUT);
        s.roundBox(2.229f, .304f, 7.138f, 3.064f, .278f, 1.112f, .161f, TEAL);
        s.roundBox(2.229f, .621f, 7.551f, 3.065f, .783f, .303f, .127f, TEAL);
        for (int i = -1; i <= 1; i++) {
            float x = 2.229f + i * .83f;
            s.roundBox(x, .499f, 6.982f, .809f, .204f, .833f, .106f, 0x70B9A3);
            s.roundBox(x, .792f, 7.318f, .809f, .507f, .238f, .106f, MOSS);
        }
        for (int sign : new int[] {-1, 1}) {
            s.roundBox(2.229f + sign * 1.394f, .556f, 7.102f, .266f, .451f, 1.056f, .109f, MOSS);
        }
        s.roundBox(1.313f, .831f, 7.038f, .497f, .461f, .258f, .12f, SAFFRON);
        s.roundBox(3.085f, .801f, 7.038f, .508f, .404f, .26f, .119f, LINEN);
        s.ellipsoid(2.724f, .762f, 6.964f, .222f, .195f, .12f, CLAY);
        // A striped throw drapes over both sides of the backrest.
        s.roundBox(1.802f, 1.062f, 7.444f, .581f, .059f, .602f, .056f, LINEN);
        s.box(1.802f, .783f, 7.724f, .572f, .578f, .061f, LINEN);
        s.box(1.802f, .694f, 7.762f, .572f, .058f, .026f, CLAY);
        s.box(1.802f, .575f, 7.762f, .572f, .044f, .026f, CLAY);
        s.box(1.802f, .867f, 7.173f, .572f, .366f, .059f, LINEN);
        s.roundBox(1.802f, .626f, 6.924f, .572f, .063f, .559f, .058f, LINEN);
        for (int i = 0; i < 6; i++) {
            s.box(1.566f + i * .095f, .463f, 7.724f, .055f, .098f, .055f, LINEN);
        }

        // Low coffee table, stacked art books and a cup.
        s.shadow(2.249f, 5.411f, 1.014f, .654f, .208f);
        legs(s, 2.249f, 5.411f, 1.006f, .418f, .386f, .084f, OAK);
        s.roundBox(2.249f, .436f, 5.411f, 1.441f, .101f, .794f, .32f, MILK);
        s.box(2.028f, .521f, 5.488f, .446f, .069f, .321f, CLAY);
        s.box(2.034f, .582f, 5.48f, .388f, .055f, .306f, INK);
        s.box(2.034f, .614f, 5.48f, .247f, .011f, .168f, ASH);
        mug(s, 2.613f, .487f, 5.326f, SAFFRON);
        floorPlant(s, .52f, 4.49f, .924f);
        standingLamp(s, 4.29f, 7.273f);
    }

    private static void studio(Shapes s) {
        s.roundBox(8.596f, .009f, 1.807f, 2.037f, .018f, 2.426f, .411f, 0xB7D2CC);
        s.shadow(8.557f, .72f, 1.66f, .71f, .196f);
        legs(s, 8.557f, .715f, 2.1f, .651f, .759f, .076f, INK);
        s.box(9.305f, .417f, .718f, .519f, .667f, .733f, OAK);
        for (int i = 0; i < 3; i++) {
            s.box(9.305f, .211f + i * .212f, 1.101f, .491f, .192f, .046f, ASH);
            s.box(9.305f, .239f + i * .212f, 1.134f, .154f, .028f, .03f, WALNUT);
        }
        s.roundBox(8.557f, .806f, .715f, 2.526f, .096f, .932f, .063f, ASH);
        s.roundBox(8.596f, .871f, .712f, 1.292f, .035f, .732f, .092f, 0x547B77);
        s.box(8.478f, .927f, .523f, .398f, .077f, .219f, INK);
        s.box(8.478f, 1.049f, .497f, .102f, .264f, .089f, INK);
        s.roundBox(8.478f, 1.407f, .504f, 1.087f, .612f, .089f, .036f, INK);
        s.box(8.478f, 1.407f, .556f, 1.005f, .526f, .024f, 0x7CC5C8);
        s.box(8.336f, 1.407f, .573f, .569f, .389f, .018f, LINEN);
        s.box(8.766f, 1.407f, .573f, .221f, .389f, .018f, 0x366B80);
        s.roundBox(8.478f, .922f, .933f, .831f, .069f, .236f, .037f, INK);
        for (int i = 0; i < 3; i++) {
            s.box(8.478f, .966f, .862f + .067f * i, .74f, .018f, .038f, 0x809492);
        }
        s.ellipsoid(9.064f, .935f, .917f, .078f, .068f, .114f, MILK);
        mug(s, 9.51f, .854f, .862f, TEAL);
        // Articulated brass task lamp.
        s.cylinder(7.597f, .899f, .584f, .159f, .091f, INK);
        s.rod(7.597f, .944f, .584f, 7.493f, 1.417f, .476f, .035f, BRASS);
        s.rod(7.493f, 1.417f, .476f, 7.763f, 1.657f, .757f, .035f, BRASS);
        s.ellipsoid(7.763f, 1.597f, .757f, .168f, .151f, .168f, SAFFRON);
        s.cylinder(7.763f, 1.509f, .757f, .174f, .082f, SAFFRON);

        // Swivel chair.
        s.shadow(8.473f, 1.788f, .703f, .684f, .24f);
        s.cylinder(8.473f, .108f, 1.788f, .341f, .101f, INK);
        s.cylinder(8.473f, .301f, 1.788f, .07f, .323f, INK);
        s.roundBox(8.473f, .511f, 1.788f, .745f, .178f, .692f, .175f, 0xE19049);
        s.roundBox(8.473f, .816f, 2.104f, .718f, .699f, .161f, .079f, SAFFRON);
        s.box(8.473f, .743f, 2.189f, .088f, .455f, .048f, INK);
        s.box(8.473f, .953f, 2.189f, .369f, .075f, .057f, INK);
        shelf(s);
        floorPlant(s, 9.59f, 2.815f, .872f);
    }

    private static void shelf(Shapes s) {
        s.shadow(10.513f, 1.63f, .455f, 1.514f, .179f);
        s.box(10.735f, .89f, 1.609f, .078f, 1.78f, 2.606f, WALNUT);
        for (int side : new int[] {-1, 1}) {
            s.box(10.449f, .89f, 1.609f + side * 1.263f, .553f, 1.78f, .084f, OAK);
        }
        for (int i = 0; i <= 3; i++) {
            float shelfY = .099f + i * .548f;
            s.box(10.447f, shelfY, 1.609f, .575f, .083f, 2.458f, ASH);
            if (i == 3) break;
            for (int j = 0; j < 8; j++) {
                float h = .301f + .033f * ((i * 3 + j) % 5);
                float z = .494f + .151f * j + (i == 1 ? 1.165f : 0f);
                s.box(
                        10.412f,
                        shelfY + .042f + h / 2f,
                        z,
                        .439f,
                        h,
                        .14f,
                        SPINES[(i * 3 + j) % SPINES.length]);
            }
            float z = i == 1 ? 1.003f : 2.187f;
            s.roundBox(10.44f, shelfY + .21f, z, .489f, .336f, .836f, .025f, i == 0 ? TEAL : LINEN);
            s.box(10.179f, shelfY + .22f, z, .038f, .083f, .21f, WALNUT);
        }
        // Display pieces visible from the high camera as well as from the side.
        s.box(10.447f, 1.832f, .918f, .423f, .092f, .575f, TEAL);
        s.box(10.463f, 1.913f, .912f, .431f, .071f, .517f, LINEN);
        s.box(10.447f, 1.988f, .938f, .387f, .08f, .481f, CLAY);
        s.ellipsoid(10.453f, 1.977f, 2.279f, .207f, .213f, .207f, MINT);
        s.cylinder(10.453f, 2.171f, 2.279f, .097f, .149f, MINT);
        s.cylinder(10.453f, 2.253f, 2.279f, .108f, .045f, TEAL);
        s.cylinder(10.453f, 2.279f, 2.279f, .067f, .012f, INK);
    }

    private static void bedroom(Shapes s) {
        s.roundBox(9.073f, .009f, 5.752f, 2.955f, .018f, 2.906f, .26f, 0xD9B6A0);
        s.shadow(9.486f, 5.752f, 1.686f, 1.457f, .231f);
        // Headboard on the far east side so both doors stay usable.
        s.roundBox(9.478f, .192f, 5.752f, 2.625f, .336f, 2.101f, .093f, OAK);
        s.roundBox(10.658f, .645f, 5.752f, .198f, 1.18f, 2.22f, .086f, WALNUT);
        for (int i = 0; i < 8; i++) {
            s.roundBox(10.551f, .845f, 4.875f + .251f * i, .098f, .671f, .222f, .042f, 0xE0B581);
        }
        s.roundBox(9.365f, .465f, 5.752f, 2.32f, .235f, 2.054f, .135f, MILK);
        s.roundBox(8.993f, .624f, 5.752f, 1.728f, .198f, 2.119f, .102f, 0x58889C);
        s.roundBox(9.736f, .717f, 5.752f, .287f, .118f, 2.155f, .069f, 0x97C8C5);
        s.roundBox(8.595f, .738f, 5.752f, .571f, .071f, 2.162f, .064f, LINEN);
        for (int side : new int[] {-1, 1}) {
            float z = 5.752f + .495f * side;
            s.roundBox(10.19f, .691f, z, .531f, .231f, .91f, .16f, MILK);
            float end = 5.752f + 1.067f * side;
            s.box(8.595f, .566f, end, .558f, .314f, .053f, LINEN);
            s.roundBox(9.983f, .863f, z, .191f, .278f, .498f, .081f, side == -1 ? SAFFRON : TEAL);
        }
        for (float x : new float[] {8.397f, 8.747f}) {
            s.box(x, .779f, 5.752f, .062f, .014f, 2.101f, CLAY);
            for (int side : new int[] {-1, 1}) {
                s.box(x, .574f, 5.752f + 1.095f * side, .062f, .323f, .014f, CLAY);
            }
        }
        // Leave the floor up to x=10.3 clear at both ends for the cat's turn.
        for (int side : new int[] {-1, 1}) {
            float z = 5.752f + 1.531f * side;
            s.shadow(10.63f, z, .465f, .481f, .186f);
            s.roundBox(10.63f, .304f, z, .526f, .608f, .712f, .064f, ASH);
            s.box(10.356f, .384f, z, .032f, .241f, .591f, OAK);
            s.box(10.326f, .384f, z, .036f, .041f, .196f, WALNUT);
        }
        s.cylinder(10.63f, .651f, 4.221f, .153f, .087f, BRASS);
        s.cylinder(10.63f, .816f, 4.221f, .032f, .283f, BRASS);
        s.ellipsoid(10.63f, 1.038f, 4.221f, .231f, .219f, .231f, 0xFFDE92);
        s.box(10.637f, .646f, 7.278f, .412f, .076f, .47f, TEAL);
        s.box(10.616f, .713f, 7.27f, .353f, .061f, .419f, LINEN);
        floorPlant(s, 8.665f, 4.179f, .705f);
    }

    private static void legs(
            Shapes s,
            float x,
            float z,
            float spanX,
            float spanZ,
            float height,
            float girth,
            int rgb) {
        for (int i = -1; i <= 1; i += 2) {
            for (int j = -1; j <= 1; j += 2) {
                s.box(
                        x + i * spanX / 2f,
                        height / 2f,
                        z + j * spanZ / 2f,
                        girth,
                        height,
                        girth,
                        rgb);
            }
        }
    }

    private static void mug(Shapes s, float x, float bottom, float z, int color) {
        s.cylinder(x, bottom + .096f, z, .097f, .192f, color);
        s.cylinder(x, bottom + .195f, z, .072f, .012f, 0x684A35);
        s.ellipsoid(x + .096f, bottom + .107f, z, .065f, .054f, .031f, color);
    }

    private static void standingLamp(Shapes s, float x, float z) {
        s.shadow(x, z, .453f, .453f, .196f);
        s.cylinder(x, .041f, z, .281f, .082f, INK);
        s.cylinder(x, .788f, z, .039f, 1.48f, BRASS);
        s.cylinder(x, 1.526f, z, .343f, .408f, 0xFFDD9F);
        s.cylinder(x, 1.735f, z, .346f, .035f, LINEN);
        s.cylinder(x, 1.767f, z, .073f, .051f, BRASS);
    }

    private static void floorPlant(Shapes s, float x, float z, float k) {
        s.shadow(x, z, .523f * k, .503f * k, .208f);
        s.cylinder(x, .254f * k, z, .297f * k, .508f * k, LINEN);
        s.cylinder(x, .498f * k, z, .322f * k, .113f * k, 0xC57B55);
        s.cylinder(x, .551f * k, z, .265f * k, .032f * k, 0x754F35);
        for (int i = 0; i < 6; i++) {
            double angle = i * 2.399963;
            float reach = (.315f - .039f * i) * k;
            float tipX = x + (float) Math.cos(angle) * reach;
            float tipZ = z + (float) Math.sin(angle) * reach;
            float h = (.867f + .129f * i) * k;
            s.rod(x, .564f * k, z, tipX, h, tipZ, .027f * k, 0x427A51);
            int green = (i % 3 == 0) ? 0x3C8560 : (i % 3 == 1) ? 0x66AB62 : 0x8EBD69;
            s.ellipsoid(tipX, h, tipZ, .192f * k, .242f * k, .188f * k, green);
        }
    }
}
