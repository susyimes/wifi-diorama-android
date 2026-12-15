package dev.wifidiorama;

/** Miniatures in metres, facing +Z. The caller supplies the floor transform. */
final class Residents {
    private static final int SKIN = 0xF5BC92;
    private static final int CREAM = 0xFFF3D9;
    private static final int INK = 0x292534;

    private Residents() {}

    static void person(Shapes s, int id, float phase, float motion) {
        boolean coral = id == 1;
        int top = coral ? 0xF16A55 : 0x357EE7;
        int trim = coral ? 0xB8454D : 0x2353B0;
        int trousers = coral ? 0x53415D : 0x263D58;
        int hair = coral ? 0x653D52 : 0x20304B;
        int fringe = coral ? 0x7C485A : 0x2A4064;
        float swing = (float) Math.sin(phase) * motion;
        float advance = (float) Math.cos(phase) * motion;
        // Transfer weight onto the planted foot, lowering the hips at full stride.
        float x = -.018f * advance;
        float hip = .59f - .022f * swing * swing;
        for (int side = -1; side <= 1; side += 2) {
            float step = side * swing;
            float lift = Math.max(0f, side * advance);
            float legX = .092f * side;
            float ankle = .088f + .074f * lift * lift;
            float footZ = step * .169f;
            // Bend the knee forward using two equal-length leg segments.
            float dy = hip - ankle;
            float d2 = dy * dy + footZ * footZ;
            float bend = .5f * (float) Math.sqrt(Math.max(0f, .514f * .514f / d2 - 1f));
            float kneeZ = footZ * .5f + dy * bend;
            float kneeY = (ankle + hip) * .5f + footZ * bend;
            s.rod(legX + x, hip, 0f, legX, kneeY, kneeZ, .083f, trousers);
            s.ellipsoid(legX, kneeY, kneeZ, .083f, .083f, .083f, trousers);
            s.rod(legX, kneeY, kneeZ, legX, ankle, footZ, .071f, trousers);
            s.ellipsoid(legX, ankle - .024f, footZ + .034f, .083f, .064f, .135f, CREAM);

            float elbowX = x + side * .224f;
            float elbowY = hip + .193f + .026f * step * step;
            float elbowZ = -.041f - .087f * step;
            float handX = x + side * .23f;
            float handY = hip + .015f + .062f * step * step;
            float handZ = .042f - .177f * step;
            s.rod(x + side * .16f, hip + .37f, 0f, elbowX, elbowY, elbowZ, .081f, top);
            s.ellipsoid(elbowX, elbowY, elbowZ, .08f, .08f, .08f, top);
            s.rod(elbowX, elbowY, elbowZ, handX, handY, handZ, .067f, trim);
            s.ellipsoid(handX, handY - .022f, handZ, .064f, .079f, .068f, SKIN);
        }
        s.roundBox(x, hip, 0f, .345f, .137f, .235f, .09f, trousers);
        s.ellipsoid(x, hip + .223f, 0f, .207f, .303f, .156f, top);
        s.ellipsoid(x, hip + .41f, -.04f, .198f, .097f, .165f, trim);
        s.cylinder(x, hip + .481f, 0f, .09f, .141f, SKIN);

        float head = hip + (coral ? .657f : .686f);
        s.ellipsoid(x, head, .026f, .222f, .233f, .215f, SKIN);
        s.ellipsoid(x, head + .107f, .004f, .243f, .176f, .241f, hair);
        s.ellipsoid(x, head - .012f, -.098f, .226f, coral ? .289f : .191f, .146f, hair);
        for (int side = -1; side <= 1; side += 2) {
            s.ellipsoid(
                    x + side * .2f, head + .003f, .049f, .046f, coral ? .191f : .112f, .097f, hair);
            s.ellipsoid(x + side * .082f, head - .012f, .225f, .022f, .033f, .014f, INK);
            s.ellipsoid(x + side * .116f, head - .064f, .198f, .033f, .014f, .013f, 0xEB8977);
        }
        s.ellipsoid(x - .07f, head + .125f, .175f, .132f, .084f, .075f, fringe);
        s.ellipsoid(x + .102f, head + .128f, .157f, .098f, .071f, .069f, hair);
        s.ellipsoid(x, head - .069f, .233f, .027f, .012f, .009f, 0xA94F4B);
        if (coral) {
            // A high tied ponytail reads clearly even when viewed from above.
            s.ellipsoid(x, head + .126f, -.209f, .11f, .103f, .085f, 0xFFD16D);
            s.ellipsoid(x + .032f * swing, head + .041f, -.282f, .119f, .194f, .111f, fringe);
            s.ellipsoid(x + .155f, head + .146f, .143f, .051f, .027f, .046f, 0xFFCD66);
        } else {
            for (int side = -1; side <= 1; side += 2) {
                s.rod(
                        x + side * .048f,
                        hip + .399f,
                        .124f,
                        x + side * .055f,
                        hip + .282f,
                        .157f,
                        .011f,
                        CREAM);
            }
        }
    }

    static void cat(Shapes s, float phase, float motion) {
        int coat = 0xF49331;
        int stripe = 0xB6531E;
        float sway = motion * (float) Math.sin(phase);
        float y = .242f + .009f * sway * sway;
        float x = .013f * sway;
        for (int pair = -1; pair <= 1; pair += 2) {
            // Stagger the hind paws so the walk has four distinct footfalls.
            float angle = pair == 1 ? phase : phase + 1.85f;
            float reach = (float) Math.sin(angle) * motion;
            float advance = (float) Math.cos(angle) * motion;
            for (int side = -1; side <= 1; side += 2) {
                float legX = side * .071f;
                float z = pair * .151f;
                float pawZ = z + .068f * side * reach;
                float pawY = .035f + .047f * Math.max(0f, side * advance);
                s.rod(legX, y, z, legX, pawY, pawZ, .043f, coat);
                s.ellipsoid(legX, pawY, pawZ + .014f, .049f, .035f, .063f, CREAM);
            }
        }
        s.ellipsoid(0f, y, -.015f, .128f, .129f, .259f, coat);
        for (int i = 0; i < 3; i++) {
            s.ellipsoid(
                    0f,
                    y + .089f,
                    -.134f + i * .077f,
                    .098f,
                    i == 0 ? .032f : .045f,
                    .018f,
                    stripe);
        }
        s.ellipsoid(x, y - .017f, .159f, .098f, .113f, .073f, CREAM);
        s.ellipsoid(x, y + .035f, .177f, .12f, .035f, .091f, 0x007F78);
        s.ellipsoid(x, y + .005f, .255f, .026f, .026f, .026f, 0xFFD365);
        float head = y + .109f;
        s.ellipsoid(x, head, .226f, .163f, .138f, .141f, coat);
        for (int side = -1; side <= 1; side += 2) {
            float earX = x + side * .098f;
            s.cone(earX, head + .117f, .2f, .069f, .169f, coat);
            s.cone(earX, head + .128f, .233f, .041f, .107f, 0xED846B);
            s.ellipsoid(x + side * .07f, head + .005f, .354f, .019f, .026f, .015f, INK);
            s.ellipsoid(x + side * .035f, head - .043f, .356f, .051f, .039f, .023f, CREAM);
            s.ellipsoid(x + side * .047f, head + .11f, .285f, .015f, .021f, .049f, stripe);
        }
        s.ellipsoid(x, head + .113f, .285f, .014f, .025f, .06f, stripe);
        s.ellipsoid(x, head - .024f, .38f, .018f, .012f, .011f, INK);
        float tailX = .065f + .084f * sway;
        s.rod(0f, y, -.21f, tailX * .45f, y + .078f, -.355f, .035f, coat);
        s.ellipsoid(tailX * .45f, y + .078f, -.355f, .035f, .035f, .035f, coat);
        s.rod(tailX * .45f, y + .078f, -.355f, tailX, y + .216f, -.391f, .034f, coat);
        s.ellipsoid(tailX, y + .216f, -.391f, .034f, .034f, .034f, stripe);
        s.rod(tailX, y + .216f, -.391f, tailX + .044f, y + .266f, -.337f, .032f, CREAM);
        s.ellipsoid(tailX + .044f, y + .266f, -.337f, .032f, .032f, .032f, CREAM);
    }
}
