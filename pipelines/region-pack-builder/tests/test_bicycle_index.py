import unittest

from region_pack_builder.bicycle_index import (
    BARRIER, CONDITIONAL, DENIED, DISMOUNT, INCOMPLETE, VERIFIED,
    classify_node, classify_way, classify_turn,
)


class BicycleIndexTest(unittest.TestCase):
    def way(self, **tags):
        return classify_way({"highway": "residential", "surface": "asphalt", **tags})

    def test_explicit_one_way_and_bike_exception(self):
        self.assertEqual(self.way(oneway="yes"), (VERIFIED, DENIED))
        self.assertEqual(self.way(oneway="-1"), (DENIED, VERIFIED))
        self.assertEqual(self.way(oneway="yes", **{"oneway:bicycle": "no"}), (VERIFIED, VERIFIED))
        self.assertEqual(self.way(access="private", bicycle="designated"), (VERIFIED, VERIFIED))

    def test_unsupported_conditions_and_missing_facts_never_prove_permission(self):
        for key in ["access:conditional", "oneway:bicycle:conditional", "bicycle:conditional"]:
            self.assertEqual(self.way(**{key: "no @ (wet)"}), (CONDITIONAL, CONDITIONAL))
        for tags in [{"bicycle": "permit"}, {"access": "customers"}, {"surface": "unknown"}, {"bridge": "yes"}]:
            self.assertEqual(self.way(**tags), (INCOMPLETE, INCOMPLETE))
        self.assertEqual(self.way(bicycle="private"), (DENIED, DENIED))
        self.assertEqual(self.way(bicycle="dismount"), (DISMOUNT, DISMOUNT))

    def test_barriers_turns_and_unknown_exceptions(self):
        self.assertEqual(classify_node({"barrier": "gate", "bicycle": "no"}), BARRIER)
        self.assertEqual(classify_node({"barrier": "gate"}), INCOMPLETE)
        self.assertEqual(classify_node({"access:conditional": "no @ (wet)"}), CONDITIONAL)
        self.assertEqual(classify_turn({"type": "restriction", "restriction": "no_left_turn"}), 1)
        self.assertEqual(classify_turn({"type": "restriction", "restriction": "only_straight_on"}), 2)
        self.assertEqual(classify_turn({"type": "restriction", "except": "bicycle", "restriction": "no_left_turn"}), 0)
        self.assertIsNone(classify_turn({"type": "restriction", "restriction:conditional": "no_left_turn @ (wet)"}))
