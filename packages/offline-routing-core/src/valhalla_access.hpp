#pragma once

#include "bicycle_access.hpp"
#include "bicycle_index.hpp"
#include <valhalla/baldr/graphreader.h>
#include <valhalla/proto/api.pb.h>

namespace traverse::route::detail {

inline tv_route_access_reason_t bicycle_node(valhalla::baldr::GraphReader& reader,
                                            const valhalla::baldr::GraphId& id) {
    using namespace valhalla::baldr;
    if (!id.is_valid()) return TV_ROUTE_ACCESS_INCOMPLETE;
    const auto* node = reader.nodeinfo(id);
    if (!node) return TV_ROUTE_ACCESS_INCOMPLETE;
    if (!(node->access() & kBicycleAccess) || node->private_access()) return TV_ROUTE_ACCESS_BARRIER;
    return node->type() == NodeType::kStreetIntersection ? TV_ROUTE_ACCESS_VERIFIED : TV_ROUTE_ACCESS_RESTRICTED;
}

inline tv_route_access_reason_t bicycle_edge(const valhalla::baldr::DirectedEdge& edge,
                                            const valhalla::TripLeg::Edge& used) {
    using namespace valhalla::baldr;
    if (edge.is_shortcut()) return TV_ROUTE_ACCESS_INCOMPLETE;
    if (!(edge.forwardaccess() & kBicycleAccess)) return TV_ROUTE_ACCESS_DIRECTION;
    if (edge.dismount() || edge.use() == Use::kSteps || edge.surface() == Surface::kImpassable ||
        used.travel_mode() == valhalla::TravelMode::kPedestrian) return TV_ROUTE_ACCESS_DISMOUNT;
    if (used.has_time_restrictions() || (edge.access_restriction() & kBicycleAccess))
        return TV_ROUTE_ACCESS_CONDITIONAL;
    if (edge.destonly() || edge.part_of_complex_restriction() ||
        ((edge.start_restriction() | edge.end_restriction()) & kBicycleAccess) ||
        used.travel_mode() != valhalla::TravelMode::kBicycle ||
        (edge.use() != Use::kCycleway && edge.use() != Use::kRoad && edge.use() != Use::kServiceRoad))
        return TV_ROUTE_ACCESS_RESTRICTED;
    return TV_ROUTE_ACCESS_VERIFIED;
}

inline tv_route_access_v1_t audit_bicycle_trip(const valhalla::Api& api, valhalla::baldr::GraphReader& reader,
                                              size_t waypoint_count, bool loop, const BicycleIndex* index) {
    using namespace valhalla::baldr;
    BicycleAudit audit;
    BicycleIndex::Traversal first{}, prior{};
    bool have_prior = false;
    float first_from = 0, prior_to = 0;
    if (api.trip().routes_size() != 1) return audit.finish(loop, false);
    const auto& route = api.trip().routes(0);
    if (static_cast<size_t>(route.legs_size()) + 1 != waypoint_count) audit.flag(TV_ROUTE_ACCESS_INCOMPLETE);
    for (const auto& leg : route.legs()) {
        if (leg.node_size() < 2) audit.flag(TV_ROUTE_ACCESS_INCOMPLETE);
        for (int i = 0; i + 1 < leg.node_size(); ++i) {
            const auto& node = leg.node(i);
            if (!node.has_edge() || node.edge().id() == 0) {
                audit.flag(TV_ROUTE_ACCESS_INCOMPLETE);
                continue;
            }
            const auto& used = node.edge();
            const GraphId id(used.id());
            const auto tile = reader.GetGraphTile(id);
            if (!tile || id.id() >= tile->header()->directededgecount()) {
                audit.flag(TV_ROUTE_ACCESS_INCOMPLETE);
                continue;
            }
            const auto* edge = tile->directededge(id);
            const auto [start, end] = reader.GetDirectedEdgeNodes(tile, edge);
            if (!start.is_valid() || !end.is_valid()) audit.flag(TV_ROUTE_ACCESS_INCOMPLETE);
            if (index && start.is_valid() && end.is_valid()) {
                const auto a = reader.GetGraphTile(start);
                const auto b = reader.GetGraphTile(end);
                if (!a || !b) {
                    audit.flag(TV_ROUTE_ACCESS_INCOMPLETE);
                } else {
                    const auto from = a->get_node_ll(start);
                    const auto to = b->get_node_ll(end);
                    const auto proof = index->traversal(tile->edgeinfo(edge).wayid(), edge->forward(),
                                                        from.lat(), from.lng(), to.lat(), to.lng());
                    audit.flag(proof.edge);
                    if (used.source_along_edge() == 0) audit.flag(proof.start);
                    if (used.target_along_edge() == 1) audit.flag(proof.end);
                    if (!have_prior) {
                        first = proof;
                        first_from = used.source_along_edge();
                        have_prior = true;
                    } else if (prior_to == 1 && used.source_along_edge() == 0) {
                        audit.flag(index->transition(prior, proof));
                    }
                    prior = proof;
                    prior_to = used.target_along_edge();
                }
            }
            audit.visit({id.value, start.value, end.value, used.source_along_edge(), used.target_along_edge(),
                         edge->localedgeidx(), edge->restrictions(), bicycle_edge(*edge, used),
                         bicycle_node(reader, start), bicycle_node(reader, end)});
        }
    }
    if (loop && index && have_prior && prior_to == 1 && first_from == 0) {
        audit.flag(index->transition(prior, first));
    }
    return audit.finish(loop, index && have_prior);
}

} // namespace traverse::route::detail
