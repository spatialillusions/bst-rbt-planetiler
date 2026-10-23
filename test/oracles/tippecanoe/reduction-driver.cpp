// Harness for unmodified upstream functions extracted by build-tiny-polygon-oracle.py.
// Upstream code and redistribution conditions are preserved in LICENSE.md beside the binary.
#include <iostream>
#include <iomanip>
#include <vector>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include "errors.hpp"
#include "upstream-reduction.inc"

int main() {
    std::cout << std::setprecision(17) << std::boolalpha;
    int zoom, detail;
    double tiny_size, accumulator;
    size_t count;
    while (std::cin >> zoom >> detail >> tiny_size >> accumulator >> count) {
        if (zoom < 0 || zoom > 24 || detail < 0 || zoom + detail > 32 ||
            !std::isfinite(tiny_size) || tiny_size <= 0 || tiny_size > 32 ||
            !std::isfinite(accumulator) || count > 10000) return 2;
        std::vector<drawvec> features;
        size_t total = 0;
        for (size_t feature = 0; feature < count; feature++) {
            size_t vertices;
            if (!(std::cin >> vertices) || vertices > 1000000 || (total += vertices) > 1000000) return 2;
            drawvec geometry;
            for (size_t i = 0; i < vertices; i++) {
                int op;
                long long x, y;
                if (!(std::cin >> op >> x >> y) || (op != VT_MOVETO && op != VT_LINETO) ||
                    x < -(1LL << 39) || x >= (1LL << 39) || y < -(1LL << 39) || y >= (1LL << 39)) return 2;
                geometry.emplace_back(op, x, y);
            }
            features.push_back(std::move(geometry));
        }
        std::cout << "{\"features\":[";
        for (size_t feature = 0; feature < count; feature++) {
            if (feature) std::cout << ',';
            auto &input = features[feature];
            bool simplify, reduced;
            auto output = reduce_tiny_poly(input, zoom, detail, &simplify, &reduced, &accumulator, tiny_size);
            std::cout << "{\"stillNeedsSimplification\":" << simplify << ",\"reducedAway\":" << reduced
                      << ",\"accumulatedArea\":" << accumulator << ",\"inputRingAreas\":[";
            bool first = true;
            for (size_t i = 0; i < input.size();) {
                size_t j = i + 1;
                while (j < input.size() && input[j].op == VT_LINETO) j++;
                if (!first) std::cout << ',';
                std::cout << get_area(input, i, j);
                first = false;
                i = j;
            }
            std::cout << "],\"commands\":[";
            for (size_t i = 0; i < output.size(); i++) {
                if (i) std::cout << ',';
                std::cout << '[' << (int) output[i].op << ',' << (long long) output[i].x << ',' << (long long) output[i].y << ']';
            }
            std::cout << "]}";
        }
        std::cout << "],\"finalAccumulatedArea\":" << accumulator << "}\n";
    }
    return std::cin.eof() ? 0 : 2;
}
