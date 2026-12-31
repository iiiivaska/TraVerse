#pragma once

#include "tv_route_core.h"
#include <cstdint>

namespace traverse::route::detail {

struct BicycleStep {
    uint64_t id;
    uint64_t origin;
    uint64_t destination;
    float from;
    float to;
    uint32_t local_index;
    uint32_t turns;
    tv_route_access_reason_t edge = TV_ROUTE_ACCESS_VERIFIED;
    tv_route_access_reason_t start = TV_ROUTE_ACCESS_VERIFIED;
    tv_route_access_reason_t end = TV_ROUTE_ACCESS_VERIFIED;
};

class BicycleAudit {
public:
    void flag(tv_route_access_reason_t reason) {
        if (result_.verdict == TV_ROUTE_ACCESS_DENIED || reason == TV_ROUTE_ACCESS_VERIFIED) return;
        if (reason == TV_ROUTE_ACCESS_DIRECTION || reason == TV_ROUTE_ACCESS_DISMOUNT ||
            reason == TV_ROUTE_ACCESS_TURN || reason == TV_ROUTE_ACCESS_BARRIER) {
            result_.verdict = TV_ROUTE_ACCESS_DENIED;
            result_.reason = reason;
        } else if (result_.reason == TV_ROUTE_ACCESS_NO_EVIDENCE) {
            result_.reason = reason == TV_ROUTE_ACCESS_NO_EVIDENCE ? TV_ROUTE_ACCESS_INCOMPLETE : reason;
        }
    }

    void visit(const BicycleStep& step) {
        flag(step.edge);
        if (!(step.from >= 0 && step.to <= 1 && step.from < step.to)) flag(TV_ROUTE_ACCESS_INCOMPLETE);
        if (step.from == 0) flag(step.start);
        if (step.to == 1) flag(step.end);
        if (result_.edge_count == 0) first_ = step;
        else transition(previous_, step);
        previous_ = step;
        ++result_.edge_count;
    }

    tv_route_access_v1_t finish(bool loop, bool source_preserved) {
        if (result_.edge_count == 0) flag(TV_ROUTE_ACCESS_INCOMPLETE);
        else if (loop) transition(previous_, first_);
        if (!source_preserved) flag(TV_ROUTE_ACCESS_UNATTESTED);
        if (result_.reason == TV_ROUTE_ACCESS_NO_EVIDENCE) {
            result_.verdict = TV_ROUTE_ACCESS_ALLOWED;
            result_.reason = TV_ROUTE_ACCESS_VERIFIED;
        }
        return result_;
    }

private:
    void transition(const BicycleStep& a, const BicycleStep& b) {
        if (a.id == b.id && a.to == b.from && a.to > 0 && a.to < 1) return;
        if (a.to != 1 || b.from != 0 || a.destination != b.origin || b.local_index >= 8) {
            flag(TV_ROUTE_ACCESS_INCOMPLETE);
        } else if ((a.turns & (1u << b.local_index)) != 0) {
            flag(TV_ROUTE_ACCESS_TURN);
        }
    }

    BicycleStep first_{}, previous_{};
    tv_route_access_v1_t result_{1, TV_ROUTE_ACCESS_UNKNOWN, TV_ROUTE_ACCESS_NO_EVIDENCE, 0};
};

} // namespace traverse::route::detail
