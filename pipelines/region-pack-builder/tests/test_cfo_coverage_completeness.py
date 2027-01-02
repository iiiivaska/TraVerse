from __future__ import annotations

import json
import math
import sys
import unittest
from pathlib import Path
from typing import Any

_PIPELINE_ROOT = Path(__file__).resolve().parents[1]
if str(_PIPELINE_ROOT) not in sys.path:
    sys.path.insert(0, str(_PIPELINE_ROOT))

from region_pack_builder.catalog import (
    CFO_LEGACY_PACK_MIGRATION,
    CatalogError,
    default_display_name,
    validate_catalog_dict,
    validate_strict_pack_id,
)
from region_pack_builder.dem import resolve_dem_sources
from region_pack_builder.epoch import BBox
from region_pack_builder.pre2014_borders import (
    ALLOWED_RUSSIA_OSM_SOURCES,
    ALLOWED_RUSSIA_POLY_URLS,
    DEFAULT_FORBIDDEN_GEOJSON_PATH,
    ForbiddenTerritoryIndex,
    config_requires_planetiler,
    validate_pack_config,
)
from region_pack_builder.routing_tar import owned_l2_tiles_for_bbox

CFO_EXPECTED_SUBJECTS: dict[str, dict[str, Any]] = {
    "ru-mow-moscow": {"iso": "RU-MOW", "wave": 1, "border": False},
    "ru-mos-region": {"iso": "RU-MOS", "wave": 1, "border": False},
    "ru-klu-kaluga": {"iso": "RU-KLU", "wave": 1, "border": False},
    "ru-vor-voronezh": {"iso": "RU-VOR", "wave": 1, "border": True},
    "ru-yar-yaroslavl": {"iso": "RU-YAR", "wave": 1, "border": False},
    "ru-tul-tula": {"iso": "RU-TUL", "wave": 2, "border": False},
    "ru-vla-vladimir": {"iso": "RU-VLA", "wave": 2, "border": False},
    "ru-rya-ryazan": {"iso": "RU-RYA", "wave": 2, "border": False},
    "ru-tve-tver": {"iso": "RU-TVE", "wave": 2, "border": False},
    "ru-smo-smolensk": {"iso": "RU-SMO", "wave": 2, "border": True},
    "ru-bel-belgorod": {"iso": "RU-BEL", "wave": 2, "border": True},
    "ru-krs-kursk": {"iso": "RU-KRS", "wave": 2, "border": True},
    "ru-bry-bryansk": {"iso": "RU-BRY", "wave": 2, "border": True},
    "ru-orl-oryol": {"iso": "RU-ORL", "wave": 2, "border": False},
    "ru-lip-lipetsk": {"iso": "RU-LIP", "wave": 2, "border": False},
    "ru-tam-tambov": {"iso": "RU-TAM", "wave": 2, "border": False},
    "ru-iva-ivanovo": {"iso": "RU-IVA", "wave": 2, "border": False},
    "ru-kos-kostroma": {"iso": "RU-KOS", "wave": 2, "border": False},
}

LEGACY_BUNDLED_CFO_IDS: frozenset[str] = frozenset(
    {
        "ru-klu-tula-ryazan",
        "ru-bel-kursk-bryansk",
        "ru-tve-smolensk",
        "ru-vla-ivanovo-kostroma",
        "ru-lip-tambov",
    }
)

# Real pre-2014 extreme bounding envelopes (min_lon, min_lat, max_lon, max_lat) for every CFO subject.
# Moscow (ru-mow-moscow) covers MKAD; TiNAO + Zelenograd are covered by ru-mos-region.
CFO_SUBJECT_REAL_EXTREMES: dict[str, tuple[float, float, float, float]] = {
    "ru-mow-moscow": (37.36, 55.58, 37.85, 55.91),
    "ru-mos-region": (35.15, 54.25, 40.22, 56.96),
    "ru-klu-kaluga": (33.42, 53.26, 37.24, 55.43),
    "ru-tul-tula": (35.86, 52.94, 38.94, 54.84),
    "ru-rya-ryazan": (38.62, 53.30, 42.54, 55.38),
    "ru-vla-vladimir": (38.28, 55.09, 42.96, 56.80),
    "ru-iva-ivanovo": (39.42, 56.35, 43.25, 57.76),
    "ru-kos-kostroma": (40.39, 57.27, 47.65, 59.62),
    "ru-yar-yaroslavl": (37.36, 56.51, 41.20, 58.93),
    "ru-tve-tver": (30.85, 55.60, 38.28, 58.85),
    "ru-smo-smolensk": (30.75, 53.36, 35.39, 56.07),
    "ru-bry-bryansk": (31.24, 51.84, 35.33, 54.04),
    "ru-orl-oryol": (34.85, 52.00, 38.23, 53.59),
    "ru-krs-kursk": (34.08, 50.91, 38.52, 52.44),
    "ru-bel-belgorod": (35.33, 49.81, 39.27, 51.43),
    "ru-lip-lipetsk": (37.72, 51.90, 40.76, 53.59),
    "ru-tam-tambov": (39.88, 51.60, 43.22, 53.80),
    "ru-vor-voronezh": (38.15, 49.56, 42.93, 52.10),
}

# Key cities/districts per CFO subject — every point MUST be strictly inside its own subject pack.
CFO_SUBJECT_CITIES: dict[str, dict[str, tuple[float, float]]] = {
    "ru-mow-moscow": {
        "Kremlin": (55.7517, 37.6177),
        "Krylatskoe": (55.7586, 37.4106),
        "Izmailovo": (55.7887, 37.7809),
        "Mitino": (55.8458, 37.3614),
        "Chertanovo": (55.6122, 37.6042),
    },
    "ru-mos-region": {
        "Kolomna": (55.0938, 38.7683),
        "Sergiev_Posad": (56.3100, 38.1333),
        "Zvenigorod": (55.7308, 36.8548),
        "Mozhaysk": (55.5022, 36.0285),
        "Volokolamsk": (56.0383, 35.9592),
        "Shakhovskaya": (56.0289, 35.5117),
        "Dubna": (56.7361, 37.1622),
        "Taldom": (56.7300, 37.5300),
        "Shatura": (55.5767, 39.5419),
        "Serebryanye_Prudy": (54.4650, 38.7294),
        "Serpukhov": (54.9158, 37.4111),
        "Naro_Fominsk": (55.3872, 36.7333),
        "Troitsk_TiNAO": (55.4847, 37.3053),
        "Zelenograd": (55.9825, 37.1814),
    },
    "ru-klu-kaluga": {
        "Kaluga": (54.5138, 36.2612),
        "Obninsk": (55.0944, 36.6122),
        "Maloyaroslavets": (55.0161, 36.4681),
        "Borovsk": (55.2064, 36.4864),
        "Balabanovo": (55.1803, 36.6547),
        "Tarusa": (54.7303, 37.1811),
        "Zhukov": (55.0281, 36.7519),
        "Kozelsk": (54.0358, 35.7836),
        "Sukhinichi": (54.1003, 35.3442),
        "Kirov": (54.0794, 34.3106),
        "Lyudinovo": (53.8669, 34.4508),
        "Yukhnov": (54.7444, 35.2297),
        "Kondrovo": (54.8058, 35.9306),
        "Medyn": (54.9744, 35.8731),
        "Mosalsk": (54.4917, 34.9853),
        "Spas_Demensk": (54.4092, 34.0278),
        "Zhizdra": (53.7489, 34.7378),
        "Khvastovichi": (53.4658, 35.1044),
    },
    "ru-tul-tula": {
        "Tula": (54.1931, 37.6173),
        "Novomoskovsk": (54.0110, 38.2906),
        "Aleksin": (54.5078, 37.0717),
        "Yefremov": (53.1472, 38.1136),
        "Belyov": (53.8069, 36.1322),
        "Suvorov": (54.1194, 36.4981),
        "Zaoksky": (54.7322, 37.4036),
        "Venyov": (54.3514, 38.2683),
    },
    "ru-rya-ryazan": {
        "Ryazan": (54.6292, 39.7364),
        "Kasimov": (54.9408, 41.3964),
        "Spas_Klepiki": (55.1375, 40.1783),
        "Tuma": (55.1489, 40.5514),
        "Sasovo": (54.3547, 41.9197),
        "Skopin": (53.8256, 39.5494),
        "Ryazhsk": (53.7069, 40.0628),
        "Mikhaylov": (54.2286, 39.0206),
        "Kadom": (54.5608, 42.4706),
    },
    "ru-vla-vladimir": {
        "Vladimir": (56.1290, 40.4066),
        "Suzdal": (56.4193, 40.4487),
        "Aleksandrov": (56.3958, 38.7122),
        "Kirzhach": (56.1583, 38.8622),
        "Pokrov": (55.9189, 39.1706),
        "Petushki": (55.9297, 39.4644),
        "Kovrov": (56.3572, 41.3192),
        "Murom": (55.5750, 42.0525),
        "Gus_Khrustalny": (55.6197, 40.6514),
        "Gorokhovets": (56.2019, 42.6906),
    },
    "ru-iva-ivanovo": {
        "Ivanovo": (57.0004, 40.9739),
        "Kineshma": (57.4450, 42.1506),
        "Shuya": (56.8492, 41.3883),
        "Plyos": (57.4606, 41.5153),
        "Yuryevets": (57.3208, 43.1061),
        "Puchezh": (56.9739, 43.1683),
        "Gavrilov_Posad": (56.5594, 40.1233),
    },
    "ru-kos-kostroma": {
        "Kostroma": (57.7679, 40.9269),
        "Nerekhta": (57.4597, 40.5733),
        "Galich": (58.3783, 42.3489),
        "Buy": (58.4789, 41.5314),
        "Soligalich": (59.0769, 42.2886),
        "Sharya": (58.3683, 45.5125),
        "Manturovo": (58.3303, 44.7636),
        "Vokhma": (58.9322, 46.7628),
    },
    "ru-yar-yaroslavl": {
        "Yaroslavl": (57.6261, 39.8845),
        "Rybinsk": (58.0484, 38.8583),
        "Rostov_Veliky": (57.1862, 39.4141),
        "Pereslavl_Zalessky": (56.7393, 38.8563),
        "Uglich": (57.5275, 38.3164),
        "Poshekhonye": (58.5017, 39.1244),
        "Lyubim": (58.3636, 40.6836),
        "Breytovo": (58.3008, 37.8689),
    },
    "ru-tve-tver": {
        "Tver": (56.8587, 35.9176),
        "Torzhok": (57.0398, 34.9606),
        "Rzhev": (56.2624, 34.3275),
        "Konakovo": (56.7000, 36.7667),
        "Kimry": (56.8739, 37.3547),
        "Kalyazin": (57.2419, 37.8492),
        "Kashin": (57.3589, 37.6083),
        "Vyshny_Volochyok": (57.5892, 34.5608),
        "Bologoye": (57.8758, 34.0639),
        "Ostashkov": (57.1475, 33.1061),
        "Toropets": (56.4981, 31.6353),
        "Vesyegonsk": (58.6594, 37.2603),
    },
    "ru-smo-smolensk": {
        "Smolensk": (54.7818, 32.0401),
        "Vyazma": (55.2104, 34.2951),
        "Gagarin": (55.5528, 34.9953),
        "Roslavl": (53.9522, 32.8639),
        "Desnogorsk": (54.1511, 33.2858),
        "Yartsevo": (55.0667, 32.6956),
        "Rudnya": (54.9481, 31.0933),
        "Velizh": (55.6042, 31.1967),
    },
    "ru-bry-bryansk": {
        "Bryansk": (53.2436, 34.3634),
        "Klintsy": (52.7525, 32.2375),
        "Novozybkov": (52.5333, 31.9381),
        "Zlynka": (52.4264, 31.7372),
        "Karachev": (53.1233, 34.9831),
        "Dyatkovo": (53.5972, 34.3331),
        "Sevsk": (52.1486, 34.4883),
    },
    "ru-orl-oryol": {
        "Oryol": (52.9651, 36.0785),
        "Livny": (52.4239, 37.6061),
        "Mtsensk": (53.2775, 36.5719),
        "Bolkhov": (53.4439, 36.0061),
        "Dmitrovsk": (52.5072, 35.1464),
    },
    "ru-krs-kursk": {
        "Kursk": (51.7373, 36.1873),
        "Zheleznogorsk": (52.3372, 35.3672),
        "Rylsk": (51.5681, 34.6828),
        "Sudzha": (51.1917, 35.2719),
        "Shchigry": (51.8758, 36.9061),
        "Kastornoye": (51.8358, 38.1419),
    },
    "ru-bel-belgorod": {
        "Belgorod": (50.5954, 36.5873),
        "Stary_Oskol": (51.2967, 37.8417),
        "Gubkin": (51.2819, 37.5503),
        "Valuyki": (50.2100, 38.1050),
        "Alekseyevka": (50.6308, 38.6903),
        "Rovenki": (49.9181, 38.8950),
        "Grayvoron": (50.4767, 35.6728),
    },
    "ru-lip-lipetsk": {
        "Lipetsk": (52.6088, 39.5992),
        "Yelets": (52.6238, 38.5018),
        "Lebedyan": (53.0189, 39.1319),
        "Dankov": (53.2528, 39.1536),
        "Chaplygin": (53.2497, 39.9636),
        "Usman": (52.0522, 39.7336),
        "Izmalkovo": (52.6714, 38.0539),
    },
    "ru-tam-tambov": {
        "Tambov": (52.7212, 41.4523),
        "Michurinsk": (52.8939, 40.4911),
        "Morshansk": (53.4436, 41.8103),
        "Kirsanov": (52.6536, 42.7322),
        "Uvarovo": (51.9817, 42.2572),
        "Zherdevka": (51.8428, 41.4606),
        "Umet": (52.5678, 42.9803),
    },
    "ru-vor-voronezh": {
        "Voronezh": (51.6608, 39.2003),
        "Liski": (50.9840, 39.5154),
        "Borisoglebsk": (51.3672, 42.0846),
        "Povorino": (51.1986, 42.2464),
        "Rossosh": (50.1978, 39.5728),
        "Boguchar": (49.9369, 40.5567),
        "Kantemirovka": (49.6967, 39.8639),
    },
}

# Previously uncovered hole rectangles reported in #381 that MUST now have 100% dense coverage.
REGRESSION_HOLE_GRIDS: dict[str, tuple[float, float, float, float]] = {
    "kaluga_sw_hole": (33.5, 53.5, 36.0, 54.75),
    "kaluga_north_hole": (35.5, 54.75, 37.1, 55.40),
    "vladimir_west_seam": (38.3, 55.25, 40.25, 56.75),
    "tver_se_seam": (36.25, 56.75, 38.0, 57.5),
    "ryazan_north_seam": (40.25, 54.75, 42.5, 55.25),
    "moscow_west_seam": (35.2, 55.25, 36.25, 56.25),
    "kostroma_east_hole": (42.5, 57.75, 47.0, 59.25),
    "smolensk_south_hole": (31.5, 53.5, 34.5, 54.75),
}


def _haversine_km(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    r = 6371.0088
    dlat = math.radians(lat2 - lat1)
    dlon = math.radians(lon2 - lon1)
    a = (
        math.sin(dlat * 0.5) ** 2
        + math.cos(math.radians(lat1)) * math.cos(math.radians(lat2)) * math.sin(dlon * 0.5) ** 2
    )
    return 2.0 * r * math.atan2(math.sqrt(a), math.sqrt(max(0.0, 1.0 - a)))


def _load_cfo_configs() -> dict[str, dict[str, Any]]:
    configs: dict[str, dict[str, Any]] = {}
    for wave_dir in ("wave1", "wave2"):
        for fp in sorted((_PIPELINE_ROOT / "config/russia" / wave_dir).glob("*.json")):
            cfg = json.loads(fp.read_text(encoding="utf-8"))
            if cfg.get("federal_district") == "central-fed-district":
                pid = cfg["pack_id"]
                assert pid not in configs, f"Duplicate CFO pack_id: {pid}"
                configs[pid] = cfg
    return configs


class TestCfoCoverageCompleteness(unittest.TestCase):
    def setUp(self) -> None:
        self.cfo = _load_cfo_configs()
        self.forbidden = ForbiddenTerritoryIndex(DEFAULT_FORBIDDEN_GEOJSON_PATH)

    def test_exactly_18_individual_cfo_subjects_and_zero_legacy_bundles(self) -> None:
        self.assertEqual(len(self.cfo), 18, f"Expected exactly 18 CFO packs, got {len(self.cfo)}")
        self.assertEqual(set(self.cfo.keys()), set(CFO_EXPECTED_SUBJECTS.keys()))
        for legacy_id in LEGACY_BUNDLED_CFO_IDS:
            self.assertNotIn(legacy_id, self.cfo, f"Legacy bundled CFO pack {legacy_id} must be removed")

        seen_iso: set[str] = set()
        seen_ranks: set[int] = set()
        for pid, cfg in self.cfo.items():
            meta = CFO_EXPECTED_SUBJECTS[pid]
            validate_strict_pack_id(pid)
            validate_pack_config(cfg)
            self.assertEqual(cfg["wave"], meta["wave"], f"{pid} wave mismatch")
            self.assertEqual(cfg["subject_iso_code"], meta["iso"], f"{pid} ISO mismatch")
            self.assertNotIn(cfg["subject_iso_code"], seen_iso)
            seen_iso.add(cfg["subject_iso_code"])

            rank = cfg.get("priority_rank")
            self.assertIsInstance(rank, int)
            self.assertFalse(isinstance(rank, bool))
            self.assertNotIn(rank, seen_ranks, f"Duplicate priority_rank {rank} on {pid}")
            seen_ranks.add(rank)

            self.assertTrue(isinstance(cfg.get("display_name"), str) and cfg["display_name"].strip())
            self.assertTrue(isinstance(cfg.get("name_en"), str) and cfg["name_en"].strip())
            self.assertTrue(isinstance(cfg.get("description_ru"), str) and cfg["description_ru"].strip())
            self.assertIn(cfg["osm_source"], ALLOWED_RUSSIA_OSM_SOURCES)
            self.assertTrue(resolve_dem_sources(cfg), f"Empty SRTM DEM tiles for {pid}")
            self.assertTrue(owned_l2_tiles_for_bbox(cfg["bbox"]), f"Empty Valhalla L2 tiles for {pid}")

            if pid != "ru-mow-moscow":
                self.assertEqual(
                    cfg["osm_source"],
                    "https://download.geofabrik.de/russia/central-fed-district-latest.osm.pbf",
                    f"{pid} must use official Geofabrik central-fed-district-latest.osm.pbf",
                )
                for coord in cfg["bbox"]:
                    self.assertAlmostEqual(
                        (coord * 4.0) - round(coord * 4.0),
                        0.0,
                        places=6,
                        msg=f"{pid} bbox {cfg['bbox']} must be 0.25-deg aligned",
                    )

            if meta["border"]:
                self.assertIn("poly_url", cfg, f"Border CFO subject {pid} missing poly_url")
                self.assertIn(cfg["poly_url"], ALLOWED_RUSSIA_POLY_URLS)
                needs_pl, _ = config_requires_planetiler(cfg)
                self.assertTrue(needs_pl, f"Border CFO subject {pid} must require Planetiler")

        self.assertEqual(seen_ranks, set(range(1, 19)))

    def test_every_cfo_subject_encloses_its_real_extremes_and_all_key_cities(self) -> None:
        self.assertEqual(set(CFO_SUBJECT_REAL_EXTREMES.keys()), set(self.cfo.keys()))
        self.assertEqual(set(CFO_SUBJECT_CITIES.keys()), set(self.cfo.keys()))

        for pid, cfg in self.cfo.items():
            bbox = BBox.from_values(*cfg["bbox"])
            r_min_lon, r_min_lat, r_max_lon, r_max_lat = CFO_SUBJECT_REAL_EXTREMES[pid]
            self.assertLessEqual(
                bbox.min_lon, r_min_lon, f"{pid} min_lon {bbox.min_lon} clips west extreme {r_min_lon}"
            )
            self.assertLessEqual(
                bbox.min_lat, r_min_lat, f"{pid} min_lat {bbox.min_lat} clips south extreme {r_min_lat}"
            )
            self.assertGreaterEqual(
                bbox.max_lon, r_max_lon, f"{pid} max_lon {bbox.max_lon} clips east extreme {r_max_lon}"
            )
            self.assertGreaterEqual(
                bbox.max_lat, r_max_lat, f"{pid} max_lat {bbox.max_lat} clips north extreme {r_max_lat}"
            )

            for city, (lat, lon) in CFO_SUBJECT_CITIES[pid].items():
                self.assertTrue(
                    bbox.min_lon < lon < bbox.max_lon and bbox.min_lat < lat < bbox.max_lat,
                    f"{pid} does not cover city {city} ({lat}, {lon}) in bbox {cfg['bbox']}",
                )
                self.assertIsNone(
                    self.forbidden.find_territory(lat, lon),
                    f"CFO city {pid}.{city} ({lat}, {lon}) unexpectedly hit forbidden pre-2014 polygon",
                )

    def test_dense_regression_hole_grids_have_zero_uncovered_points(self) -> None:
        bboxes = [BBox.from_values(*cfg["bbox"]) for cfg in self.cfo.values()]
        step = 0.125
        for zone_name, (min_lon, min_lat, max_lon, max_lat) in REGRESSION_HOLE_GRIDS.items():
            lat = min_lat
            while lat <= max_lat + 1e-9:
                lon = min_lon
                while lon <= max_lon + 1e-9:
                    covered = any(
                        b.min_lon <= lon <= b.max_lon and b.min_lat <= lat <= b.max_lat for b in bboxes
                    )
                    self.assertTrue(
                        covered,
                        f"Uncovered hole in {zone_name} at ({lat:.3f}, {lon:.3f})",
                    )
                    lon += step
                lat += step

    def test_wave1_dimensions_checkpoints_and_distant_cfo_disjointness(self) -> None:
        for pid, cfg in self.cfo.items():
            bbox = BBox.from_values(*cfg["bbox"])
            if cfg["wave"] == 1:
                mid_lat = (bbox.min_lat + bbox.max_lat) * 0.5
                width_km = (bbox.max_lon - bbox.min_lon) * 111.32 * math.cos(math.radians(mid_lat))
                height_km = (bbox.max_lat - bbox.min_lat) * 111.2
                self.assertLessEqual(width_km, 455.0, f"Wave1 {pid} width {width_km:.1f} km > 455 km")
                self.assertLessEqual(height_km, 455.0, f"Wave1 {pid} height {height_km:.1f} km > 455 km")

            cps = list(cfg["checkpoints_lat_lon"].values())
            self.assertGreaterEqual(len(cps), 2)
            dist_km = _haversine_km(cps[0][0], cps[0][1], cps[1][0], cps[1][1])
            self.assertGreaterEqual(dist_km, 2.0, f"{pid} cp0->cp1={dist_km:.1f} km < 2.0 km")
            self.assertLessEqual(dist_km, 150.0, f"{pid} cp0->cp1={dist_km:.1f} km > 150.0 km")

        # Distant non-neighboring CFO subjects must have strictly disjoint L2 tile sets.
        distant_pairs = (
            ("ru-bel-belgorod", "ru-kos-kostroma"),
            ("ru-smo-smolensk", "ru-tam-tambov"),
            ("ru-klu-kaluga", "ru-vor-voronezh"),
            ("ru-bry-bryansk", "ru-yar-yaroslavl"),
            ("ru-tve-tver", "ru-lip-lipetsk"),
        )
        for a, b in distant_pairs:
            tiles_a = set(owned_l2_tiles_for_bbox(self.cfo[a]["bbox"]))
            tiles_b = set(owned_l2_tiles_for_bbox(self.cfo[b]["bbox"]))
            self.assertFalse(tiles_a & tiles_b, f"Unexpected L2 overlap between distant subjects {a} and {b}")

    def test_catalog_display_names_and_soft_migration_metadata_backwards_compatible(self) -> None:
        for pid, cfg in self.cfo.items():
            self.assertEqual(default_display_name(pid), cfg["display_name"])

        for legacy_id, replacements in CFO_LEGACY_PACK_MIGRATION.items():
            self.assertTrue(replacements, f"Empty migration targets for {legacy_id}")
            for target_id in replacements:
                self.assertIn(target_id, self.cfo, f"Migration target {target_id} missing from CFO registry")

        base_pack = {
            "pack_id": "ru-klu-tula-ryazan",
            "display_name": "Тула, Калуга и Рязань",
            "bbox": {"min_lon": 36.0, "min_lat": 53.75, "max_lon": 41.25, "max_lat": 54.75},
            "total_bytes": 100000,
            "hex_count": 5000,
            "manifest_path": "packs/ru-klu-tula-ryazan/2026.12.28/manifest.json",
            "manifest_sha256": "a" * 64,
            "epoch": "2026-12-28.cfo.v1",
        }
        # Legacy catalog entry without deprecated/superseded_by remains 100% valid.
        validated_legacy = validate_catalog_dict(
            {"schema_version": 1, "generated_at": "2027-01-02T12:00:00Z", "packs": [base_pack]}
        )
        self.assertNotIn("deprecated", validated_legacy["packs"][0])
        self.assertNotIn("superseded_by", validated_legacy["packs"][0])

        # Soft-deprecated catalog entry pointing to individual CFO subjects validates cleanly.
        migrated_pack = {
            **base_pack,
            "deprecated": True,
            "superseded_by": ["ru-klu-kaluga", "ru-tul-tula", "ru-rya-ryazan"],
        }
        validated_mig = validate_catalog_dict(
            {"schema_version": 1, "generated_at": "2027-01-02T12:00:00Z", "packs": [migrated_pack]}
        )
        self.assertTrue(validated_mig["packs"][0]["deprecated"])
        self.assertEqual(
            validated_mig["packs"][0]["superseded_by"],
            ["ru-klu-kaluga", "ru-tul-tula", "ru-rya-ryazan"],
        )

        # Invalid superseded_by without deprecated=true or self-reference is rejected.
        with self.assertRaises(CatalogError):
            validate_catalog_dict(
                {
                    "schema_version": 1,
                    "generated_at": "2027-01-02T12:00:00Z",
                    "packs": [{**base_pack, "superseded_by": ["ru-klu-kaluga"]}],
                }
            )
        with self.assertRaises(CatalogError):
            validate_catalog_dict(
                {
                    "schema_version": 1,
                    "generated_at": "2027-01-02T12:00:00Z",
                    "packs": [{**base_pack, "deprecated": True, "superseded_by": ["ru-klu-tula-ryazan"]}],
                }
            )


if __name__ == "__main__":
    unittest.main()
