package tech.mmarca.openwatch.devices.huawei

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The stress figures and the score against the reference arithmetic. Every expected value
 * here was printed by the reference implementation run over the same beats, the figures as the
 * bits of their floats, and each refusal is one it gave too: a figure that differs in its last
 * bit fails.
 */
class HuaweiStressHrvTest {

    @Test
    fun `the ten figures of each measurement are the original's, to the bit`() {
        for (vector in vectors) {
            val features = HuaweiStressHrv.features(vector.rri, vector.sqi, vector.seconds)

            assertNotNull(vector.name, features)
            assertEquals(vector.name, vector.features.map(::hex), features!!.map { hex(it.toRawBits()) })
        }
    }

    @Test
    fun `the factor, the score and the level of each measurement are the original's`() {
        for (vector in vectors) {
            val features = FloatArray(10) { Float.fromBits(vector.features[it]) }

            val factor = HuaweiStressScore.factor(features)

            assertEquals(vector.name, hex(vector.factor), hex(factor.toRawBits()))
            assertEquals(vector.name, vector.score, HuaweiStressScore.score(factor))
            assertEquals(vector.name, vector.level, HuaweiStressScore.level(vector.score))
            assertArrayEquals(vector.name, vector.features, IntArray(10) { features[it].toRawBits() })
        }
    }

    @Test
    fun `the seconds change nothing from 51 to 69, and outside them there are no figures`() {
        val atSixty = HuaweiStressHrv.features(atRest, good(atRest), 60)!!.map { hex(it.toRawBits()) }

        assertEquals(atSixty, HuaweiStressHrv.features(atRest, good(atRest), 51)!!.map { hex(it.toRawBits()) })
        assertEquals(atSixty, HuaweiStressHrv.features(atRest, good(atRest), 69)!!.map { hex(it.toRawBits()) })
        assertNull(HuaweiStressHrv.features(atRest, good(atRest), 50))
        assertNull(HuaweiStressHrv.features(atRest, good(atRest), 70))
    }

    @Test
    fun `fewer than 30 beats, more than 210, or a beat with no quality, give no figures`() {
        val tooMany = List(211) { 300 + it % 7 }

        assertNull(HuaweiStressHrv.features(atRest.take(29), good(atRest.take(29)), 60))
        assertNull(HuaweiStressHrv.features(tooMany, good(tooMany), 60))
        assertNull(HuaweiStressHrv.features(atRest, good(atRest).dropLast(1), 60))
    }

    @Test
    fun `only the beats of quality 100 count, and 29 of them are too few`() {
        val everyOtherOfTheFirst58 = List(atRest.size) { if (it % 2 == 0 && it < 58) 100 else 99 }

        assertEquals(29, everyOtherOfTheFirst58.count { it == 100 })
        assertNull(HuaweiStressHrv.features(atRest, everyOtherOfTheFirst58, 60))
    }

    @Test
    fun `good beats that run past 65 seconds give no figures`() {
        val longer = atRest + atRest.take(7)

        assertEquals(65_252, longer.sum())
        assertNull(HuaweiStressHrv.features(longer, good(longer), 60))
    }

    @Test
    fun `beats all too long, all of 400 ms, all alike, or none near their mean, give no figures`() {
        val tooLong = List(40) { 1500 }
        // 400 ms passes the first count of beats in range, and is then left out as too short.
        val atTheEdge = List(150) { 400 }
        val metronome = List(75) { 800 }
        val noneNearTheMean = List(72) { if (it % 2 == 0) 500 else 1300 }

        assertNull(HuaweiStressHrv.features(tooLong, good(tooLong), 60))
        assertNull(HuaweiStressHrv.features(atTheEdge, good(atTheEdge), 60))
        assertNull(HuaweiStressHrv.features(metronome, good(metronome), 60))
        assertNull(HuaweiStressHrv.features(noneNearTheMean, good(noneNearTheMean), 60))
    }

    @Test
    fun `a heart rate that varies by under one beat a minute is outside what the algorithm takes`() {
        assertNull(HuaweiStressHrv.features(hardlyVarying, good(hardlyVarying), 60))
    }

    @Test
    fun `a fast heart over close to 65 seconds has more points than the transform's window`() {
        assertEquals(64_944, fastForCloseTo65Seconds.sum())
        assertNull(HuaweiStressHrv.features(fastForCloseTo65Seconds, good(fastForCloseTo65Seconds), 60))
    }

    @Test
    fun `the factor stays between 0 and 7`() {
        val seven = hex(7.0f.toRawBits())
        val zero = hex(0.0f.toRawBits())

        assertEquals(hex(0x4086fb9e), hex(HuaweiStressScore.factor(FloatArray(10)).toRawBits()))
        assertEquals(seven, hex(HuaweiStressScore.factor(FloatArray(10) { 1e6f }).toRawBits()))
        assertEquals(seven, hex(HuaweiStressScore.factor(floatArrayOf(60f, 19f, 100f, 50f, 1f, 310f, 0.1f, 0.5f, 0.5f, 50f)).toRawBits()))
        assertEquals(zero, hex(HuaweiStressScore.factor(floatArrayOf(0f, 1f, 0f, 0f, 200f, 1500f, 0f, 2000f, 2000f, 0f)).toRawBits()))
    }

    @Test
    fun `the score runs from 15 to 90, whatever the factor`() {
        val scores = listOf(0f, 1f, 1.04f, 2f, 3.5f, 5f, 6.3f, 6.33f, 7f, -3f, 12f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)
            .map { HuaweiStressScore.score(it) }

        assertEquals(listOf(15, 15, 16, 29, 50, 71, 89, 90, 90, 15, 90, 15, 90, 15), scores)
    }

    @Test
    fun `the level changes after the scores 29, 59 and 79`() {
        val levels = listOf(-1, 0, 15, 29, 30, 59, 60, 79, 80, 90, 99).map { HuaweiStressScore.level(it) }

        assertEquals(listOf(1, 1, 1, 1, 2, 2, 3, 3, 4, 4, 4), levels)
    }

    private fun good(beats: List<Int>): List<Int> = List(beats.size) { 100 }

    private fun hex(bits: Int): String = "0x%08x".format(bits)
}

/** A measurement and what the reference implementation made of it: the figures and the factor as the bits of their floats. */
private class Vector(
    val name: String,
    val seconds: Int,
    val rri: List<Int>,
    /** Left out where every beat is a good one. */
    val sqi: List<Int> = List(rri.size) { 100 },
    val features: IntArray,
    val factor: Int,
    val score: Int,
    val level: Int,
)

private val atRest: List<Int> get() = vectors.first().rri

/** About 54 beats a minute that stay within 20 ms of their mean. */
private val hardlyVarying = listOf(
    1097, 1120, 1094, 1085, 1114, 1114, 1084, 1088, 1116, 1101, 1083, 1102, 1115, 1096, 1089, 1107, 1104, 1090, 1096, 1117,
    1100, 1085, 1106, 1112, 1086, 1087, 1115, 1102, 1089, 1093, 1116, 1096, 1089, 1106, 1108, 1087, 1091, 1117, 1104, 1085,
    1098, 1113, 1093, 1092, 1105, 1110, 1087, 1091, 1114, 1104, 1086, 1104, 1119, 1089,

)

/** About 140 beats a minute for 64.9 seconds: 130 points at two a second, where the window holds 129. */
private val fastForCloseTo65Seconds = listOf(
    434, 448, 446, 456, 441, 440, 437, 432, 434, 443, 463, 465, 464, 455, 447, 439, 429, 441, 446, 455,
    447, 450, 433, 421, 414, 412, 409, 414, 423, 427, 432, 426, 405, 395, 396, 397, 398, 412, 423, 426,
    432, 426, 416, 411, 404, 408, 428, 433, 441, 446, 443, 448, 434, 427, 439, 435, 458, 463, 464, 454,
    453, 441, 436, 427, 439, 450, 455, 451, 443, 432, 418, 412, 403, 411, 419, 428, 432, 420, 419, 404,
    394, 394, 402, 403, 420, 419, 428, 431, 415, 418, 413, 404, 414, 424, 434, 443, 456, 449, 433, 430,
    430, 436, 444, 451, 467, 462, 459, 444, 432, 429, 438, 439, 447, 451, 448, 442, 430, 413, 407, 405,
    409, 419, 430, 424, 421, 417, 403, 399, 389, 393, 406, 416, 428, 433, 426, 423, 405, 414, 407, 419,
    435, 442, 457, 444, 442, 443, 432, 437, 437, 455, 463,

)

/**
 * Synthetic measurements: a base beat with a slow and a breathing-paced wave and a fixed-seed
 * jitter, some with beats of poor quality or out of range put in by hand.
 */
private val vectors = listOf(
    Vector(
        name = "at rest",
        seconds = 60,
        rri = listOf(
            806, 834, 839, 792, 802, 840, 865, 846, 823, 810, 846, 864, 836, 785, 789, 822, 829, 793, 743, 745,
            790, 789, 767, 744, 740, 770, 795, 793, 745, 760, 780, 830, 826, 787, 790, 822, 866, 843, 808, 815,
            844, 859, 832, 789, 807, 817, 839, 801, 761, 750, 783, 805, 775, 740, 729, 770, 792, 787, 757, 752,
            782, 815, 815, 795, 789, 823, 859, 840, 822, 811, 841, 862, 846, 816,
        ),
        // 18.0, 3.3012395, 140.0, 28.197548, 27.537771, 780.0, 0.42337266, 146.8196, 146.588, 35.872887
        features = intArrayOf(0x41900000, 0x40534782, 0x430c0000, 0x41e19494, 0x41dc4d5b, 0x44430000, 0x3ed8c44d, 0x4312d1d1, 0x43129687, 0x420f7dd6),
        // 3.415879
        factor = 0x405a9dc3,
        score = 49,
        level = 2,
    ),
    Vector(
        name = "a slow heart that varies a lot (level 1)",
        seconds = 60,
        rri = listOf(
            1192, 1324, 1208, 1175, 1208, 1097, 1073, 1236, 1316, 1177, 1187, 1199, 1066, 1097, 1278, 1283, 1167, 1205, 1166, 1055,
            1133, 1313, 1245, 1160, 1213, 1137, 1055, 1180, 1324, 1211, 1169, 1213, 1103, 1067, 1228, 1319, 1187, 1187, 1201, 1077,
            1094, 1270, 1288, 1169, 1204, 1175, 1061, 1132, 1311, 1250,
        ),
        // 6.0, 3.331959, 280.0, 0.31768942, 98.90709, 1180.0, 0.8143858, 560.93915, 1069.0648, 65.37827
        features = intArrayOf(0x40c00000, 0x40553ed1, 0x438c0000, 0x3ea2a830, 0x42c5d06e, 0x44938000, 0x3f507b96, 0x440c3c1b, 0x4485a213, 0x4282c1ad),
        // 1.5447944
        factor = 0x3fc5bbd3,
        score = 23,
        level = 1,
    ),
    Vector(
        name = "a fast heart (level 3)",
        seconds = 60,
        rri = listOf(
            458, 488, 508, 519, 503, 502, 500, 495, 489, 481, 473, 457, 436, 422, 408, 386, 400, 405, 431, 447,
            459, 462, 468, 470, 475, 500, 517, 533, 526, 511, 490, 459, 450, 440, 429, 425, 434, 420, 412, 405,
            412, 411, 429, 447, 479, 504, 512, 520, 512, 495, 491, 493, 483, 485, 469, 444, 420, 405, 397, 390,
            402, 411, 436, 448, 458, 458, 464, 462, 475, 504, 524, 532, 523, 494, 472, 453, 442, 432, 436, 424,
            433, 424, 414, 416, 414, 417, 435, 448, 475, 510, 510, 519, 497, 486, 487, 486, 493, 488, 464, 443,
            418, 403, 399, 399, 413, 416, 430, 443, 460, 461, 460, 472, 490, 508, 526, 533, 521, 500, 464, 440,
            440, 426, 430, 424, 421, 429, 413, 412, 412, 415,
        ),
        // 22.0, 10.550178, 120.0, 0.40901104, 14.88629, 420.0, 0.20192127, 50.051636, 493.40448, 90.41877
        features = intArrayOf(0x41b00000, 0x4128cd87, 0x42f00000, 0x3ed169e5, 0x416e2e3e, 0x43d20000, 0x3e4ec473, 0x424834e0, 0x43f6b3c6, 0x42b4d669),
        // 4.969908
        factor = 0x409f097d,
        score = 71,
        level = 3,
    ),
    Vector(
        name = "a fast heart that drifts and hardly varies beat to beat (level 4)",
        seconds = 60,
        rri = listOf(
            504, 515, 528, 538, 537, 544, 549, 563, 577, 586, 590, 593, 590, 597, 596, 606, 608, 604, 591, 583,
            579, 573, 575, 569, 557, 538, 529, 515, 509, 504, 503, 494, 481, 463, 457, 442, 439, 436, 440, 428,
            424, 416, 409, 404, 400, 397, 405, 406, 405, 408, 408, 406, 400, 403, 407, 410, 421, 431, 438, 440,
            445, 452, 448, 461, 471, 476, 498, 509, 517, 523, 528, 532, 540, 558, 569, 583, 583, 582, 582, 596,
            598, 609, 602, 604, 596, 591, 589, 584, 584, 578, 562, 548, 542, 528, 530, 524, 508, 497, 479, 472,
            460, 456, 456, 449, 443, 436, 429, 415, 406, 405, 401, 409, 406, 408, 404, 401, 399, 402, 400, 401,
        ),
        // 23.0, 17.155518, 180.0, 87.4408, 8.543462, 400.0, 0.06209345, 7.4862127, 277.292, 12.229053
        features = intArrayOf(0x41b80000, 0x41893e80, 0x43340000, 0x42aee1b1, 0x4108b205, 0x43c80000, 0x3d7e55b4, 0x40ef8f0e, 0x438aa560, 0x4143aa33),
        // 6.0039024
        factor = 0x40c01ff8,
        score = 85,
        level = 4,
    ),
    Vector(
        name = "a strong breathing rhythm",
        seconds = 60,
        rri = listOf(
            753, 808, 795, 727, 700, 742, 798, 816, 751, 696, 721, 786, 813, 770, 703, 703, 768, 816, 782, 712,
            689, 733, 794, 793, 727, 689, 703, 763, 802, 753, 689, 686, 735, 800, 785, 713, 687, 716, 787, 804,
            745, 696, 702, 765, 812, 778, 713, 708, 757, 816, 803, 732, 700, 739, 802, 811, 746, 693, 714, 772,
            810, 768, 702, 689, 744, 792, 784, 717, 680, 715, 780, 795, 742, 689, 699, 750, 799, 778, 704, 685,
        ),
        // 16.0, 4.647158, 120.0, 4.2679505, 47.186676, 700.0, 0.64602304, 544.3314, 5.3417993, 0.93033713
        features = intArrayOf(0x41800000, 0x4094b585, 0x42f00000, 0x4088930d, 0x423cbf28, 0x442f0000, 0x3f2561c4, 0x44081536, 0x40aaf005, 0x3f6e2a93),
        // 3.3072677
        factor = 0x4053aa46,
        score = 47,
        level = 2,
    ),
    Vector(
        name = "a slow drift",
        seconds = 60,
        rri = listOf(
            899, 910, 936, 932, 931, 951, 971, 976, 976, 961, 962, 977, 986, 966, 968, 962, 956, 949, 944, 925,
            909, 892, 901, 898, 876, 845, 830, 833, 839, 831, 822, 803, 817, 819, 836, 839, 835, 834, 838, 852,
            854, 873, 865, 882, 885, 913, 919, 939, 926, 933, 965, 962, 977, 981, 978, 966, 984, 979, 982, 954,
            943, 950, 956, 941, 910,
        ),
        // 15.0, 4.090626, 180.0, 94.65694, 14.137163, 960.0, 0.12858783, 18.027922, 74.18595, 4.2984834
        features = intArrayOf(0x41700000, 0x4082e668, 0x43340000, 0x42bd505a, 0x416231d2, 0x44700000, 0x3e03ac87, 0x4190392f, 0x42945f35, 0x40898d2d),
        // 3.376632
        factor = 0x40581abd,
        score = 48,
        level = 2,
    ),
    Vector(
        name = "seven beats of poor quality",
        seconds = 60,
        rri = listOf(
            827, 852, 858, 842, 820, 837, 853, 866, 864, 831, 816, 816, 814, 828, 816, 785, 770, 762, 777, 799,
            818, 807, 784, 791, 803, 831, 860, 863, 836, 819, 853, 876, 881, 855, 830, 817, 823, 831, 829, 798,
            769, 772, 775, 800, 804, 805, 791, 779, 789, 815, 851, 858, 848, 819, 845, 869, 874, 859, 828, 802,
            819, 827, 843, 815, 783, 760, 756, 783, 808, 811, 793, 780, 780,
        ),
        sqi = listOf(
            100, 100, 100, 0, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 50, 99, 100,
            100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100,
            80, 0, 99, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100,
            101, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100,
        ),
        // 18.0, 2.673522, 140.0, 10.320475, 20.100134, 800.0, 0.35287073, 73.88578, 180.21387, 63.602966
        features = intArrayOf(0x41900000, 0x402b1afc, 0x430c0000, 0x412520aa, 0x41a0cd13, 0x44480000, 0x3eb4ab79, 0x4293c585, 0x433436c0, 0x427e6970),
        // 3.3865063
        factor = 0x4058bc85,
        score = 48,
        level = 2,
    ),
    Vector(
        name = "beats too short, too long, far from the mean and far from the one before",
        seconds = 60,
        rri = listOf(
            300, 812, 807, 776, 776, 798, 838, 831, 798, 785, 1500, 825, 818, 779, 758, 788, 797, 788, 745, 741,
            1010, 766, 768, 741, 729, 741, 771, 784, 757, 740, 560, 776, 801, 801, 774, 780, 810, 827, 811, 797,
            789, 818, 835, 807, 773, 632, 796, 816, 787, 756, 744, 755, 784, 774, 742, 0, 741, 766, 782, 753,
            738, 742, 1400, 400, 777, 760, 769, 807, 829, 804, 783, 797, 812, 834,
        ),
        // 15.0, 3.5635746, 200.0, 13.37724, 36.655567, 780.0, 0.63668674, 203.56483, 148.81644, 36.58222
        features = intArrayOf(0x41700000, 0x4064119b, 0x43480000, 0x4156092d, 0x42129f4d, 0x44430000, 0x3f22fde7, 0x434b9099, 0x4314d102, 0x42125431),
        // 3.307191
        factor = 0x4053a904,
        score = 47,
        level = 2,
    ),
    Vector(
        name = "poor beats and outliers at the start, over 55 seconds",
        seconds = 55,
        rri = listOf(
            712, 742, 1450, 390, 735, 752, 746, 714, 716, 723, 722, 681, 673, 696, 682, 665, 663, 670, 708, 681,
            669, 695, 721, 720, 697, 700, 742, 748, 728, 692, 721, 724, 691, 905, 698, 687, 690, 642, 668, 682,
            684, 664, 681, 717, 744, 707, 692, 728, 739, 745, 1100, 701, 743, 723, 675, 669, 688, 680, 671, 661,
            663, 696, 687, 685, 681, 719, 729, 719, 727, 759, 744, 706, 698, 739, 736, 690, 666, 683,
        ),
        sqi = listOf(
            0, 99, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100,
            100, 100, 100, 100, 100, 60, 60, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100,
            100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100,
            100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 0, 100, 100, 100, 100, 100, 100, 100,
        ),
        // 24.0, 3.323184, 100.0, 1.2059847, 24.93698, 680.0, 0.5075134, 57.715652, 162.76938, 72.93304
        features = intArrayOf(0x41c00000, 0x4054af0c, 0x42c80000, 0x3f9a5db5, 0x41c77eef, 0x442a0000, 0x3f01ec66, 0x4266dcd4, 0x4322c4f6, 0x4291ddb7),
        // 3.7628064
        factor = 0x4070d1d2,
        score = 54,
        level = 2,
    ),
    Vector(
        name = "69 seconds",
        seconds = 69,
        rri = listOf(
            850, 878, 899, 882, 872, 865, 862, 902, 930, 922, 897, 863, 862, 867, 876, 897, 877, 847, 829, 815,
            811, 838, 851, 846, 814, 783, 784, 789, 817, 839, 835, 830, 818, 800, 818, 845, 884, 900, 885, 875,
            853, 867, 895, 909, 928, 915, 865, 859, 871, 881, 887, 878, 864, 831, 800, 799, 831, 835, 849, 819,
            795, 772, 780, 792, 822, 834, 831, 827, 802, 811, 831, 856, 898, 900, 879, 860,
        ),
        // 17.0, 3.1931555, 160.0, 58.23854, 20.753796, 860.0, 0.2797392, 145.98514, 94.73972, 16.43564
        features = intArrayOf(0x41880000, 0x404c5ca9, 0x43200000, 0x4268f444, 0x41a607c6, 0x44570000, 0x3e8f39fa, 0x4311fc32, 0x42bd7abd, 0x41837c31),
        // 3.3094292
        factor = 0x4053cdb0,
        score = 47,
        level = 2,
    ),
    Vector(
        name = "51 seconds",
        seconds = 51,
        rri = listOf(
            965, 988, 1004, 955, 973, 979, 1050, 1037, 971, 922, 934, 989, 946, 895, 886, 882, 912, 927, 916, 901,
            912, 958, 1009, 1002, 966, 976, 974, 1032, 1029, 979, 944, 956, 962, 975, 903, 857, 877, 919, 933, 924,
            876, 905, 947, 984, 999, 984, 942, 998, 1015, 1039, 978, 914, 933,
        ),
        // 11.0, 3.0624506, 200.0, 12.901325, 36.386284, 960.0, 0.42294055, 191.46355, 439.931, 60.68695
        features = intArrayOf(0x41300000, 0x4043ff31, 0x43480000, 0x414e6bd4, 0x42118b8e, 0x44700000, 0x3ed88baa, 0x433f76ab, 0x43dbf72b, 0x4272bf70),
        // 2.785297
        factor = 0x4032424e,
        score = 40,
        level = 2,
    ),
    Vector(
        name = "the first 30 beats at rest",
        seconds = 60,
        rri = listOf(
            806, 834, 839, 792, 802, 840, 865, 846, 823, 810, 846, 864, 836, 785, 789, 822, 829, 793, 743, 745,
            790, 789, 767, 744, 740, 770, 795, 793, 745, 760,
        ),
        // 8.0, 3.468908, 120.0, 9.186777, 28.35611, 780.0, 0.4093117, 170.37502, 64.42237, 24.916813
        features = intArrayOf(0x41000000, 0x405e0297, 0x42f00000, 0x4112fd0a, 0x41e2d950, 0x44430000, 0x3ed1914e, 0x432a6001, 0x4280d841, 0x41c755a2),
        // 3.2707887
        factor = 0x4051549a,
        score = 47,
        level = 2,
    ),
    Vector(
        name = "30 good beats, every other one",
        seconds = 60,
        rri = listOf(
            806, 834, 839, 792, 802, 840, 865, 846, 823, 810, 846, 864, 836, 785, 789, 822, 829, 793, 743, 745,
            790, 789, 767, 744, 740, 770, 795, 793, 745, 760, 780, 830, 826, 787, 790, 822, 866, 843, 808, 815,
            844, 859, 832, 789, 807, 817, 839, 801, 761, 750, 783, 805, 775, 740, 729, 770, 792, 787, 757, 752,
            782, 815, 815, 795, 789, 823, 859, 840, 822, 811, 841, 862, 846, 816,
        ),
        sqi = listOf(
            100, 99, 100, 99, 100, 99, 100, 99, 100, 99, 100, 99, 100, 99, 100, 99, 100, 99, 100, 99,
            100, 99, 100, 99, 100, 99, 100, 99, 100, 99, 100, 99, 100, 99, 100, 99, 100, 99, 100, 99,
            100, 99, 100, 99, 100, 99, 100, 99, 100, 99, 100, 99, 100, 99, 100, 99, 100, 99, 100, 99,
            99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99,
        ),
        // 4.0, 3.513007, 140.0, 46.29751, 45.419502, 800.0, 0.7527861, 84.657265, 164.00746, 35.419613
        features = intArrayOf(0x40800000, 0x4060d51b, 0x430c0000, 0x423930a6, 0x4235ad92, 0x44480000, 0x3f40b697, 0x42a95085, 0x432401e9, 0x420dadaf),
        // 3.1339967
        factor = 0x40489367,
        score = 45,
        level = 2,
    ),
    Vector(
        name = "at rest, with seven poor beats past the 65th second",
        seconds = 60,
        rri = listOf(
            806, 834, 839, 792, 802, 840, 865, 846, 823, 810, 846, 864, 836, 785, 789, 822, 829, 793, 743, 745,
            790, 789, 767, 744, 740, 770, 795, 793, 745, 760, 780, 830, 826, 787, 790, 822, 866, 843, 808, 815,
            844, 859, 832, 789, 807, 817, 839, 801, 761, 750, 783, 805, 775, 740, 729, 770, 792, 787, 757, 752,
            782, 815, 815, 795, 789, 823, 859, 840, 822, 811, 841, 862, 846, 816, 806, 834, 839, 792, 802, 840,
            865,
        ),
        sqi = listOf(
            100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100,
            100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100,
            100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100,
            100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 0, 0, 0, 0, 0, 0,
            0,
        ),
        // 18.0, 3.3012395, 140.0, 28.197548, 27.537771, 780.0, 0.42337266, 146.8196, 146.588, 35.872887
        features = intArrayOf(0x41900000, 0x40534782, 0x430c0000, 0x41e19494, 0x41dc4d5b, 0x44430000, 0x3ed8c44d, 0x4312d1d1, 0x43129687, 0x420f7dd6),
        // 3.415879
        factor = 0x405a9dc3,
        score = 49,
        level = 2,
    ),
)
