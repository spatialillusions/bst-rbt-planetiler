// Bounded C ABI around the pinned original Tippecanoe/Wagyu cleanup functions.
// Geometry algorithms are extracted unchanged by build-wagyu-kernel.py.
#include <vector>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <cstdint>
#include <stdexcept>
#include <mapbox/geometry/point.hpp>
#include <mapbox/geometry/multi_polygon.hpp>
#include <mapbox/geometry/wagyu/wagyu.hpp>
#include "errors.hpp"
#include "upstream-cleaning.inc"

extern "C" __declspec(dllexport) void rbt_wagyu_free(int64_t* value) { std::free(value); }

extern "C" __declspec(dllexport) int rbt_wagyu_clean(
    const int64_t* input, size_t count, size_t maximum,
    int64_t** output, size_t* output_count, char* error, size_t error_length) noexcept {
  if (!output || !output_count || !error || !error_length) return 1;
  *output = nullptr; *output_count = 0; error[0] = 0;
  try {
    if (!input || !maximum || maximum > 2000000 || count > maximum)
      throw std::runtime_error("Wagyu input exceeds vertex budget");
    drawvec geometry;
    geometry.reserve(count);
    for (size_t i = 0; i < count; i++) {
      auto op = input[i*3], x = input[i*3+1], y = input[i*3+2];
      if ((op != VT_MOVETO && op != VT_LINETO) || x < -(1LL<<25) || x > (1LL<<25) || y < -(1LL<<25) || y > (1LL<<25))
        throw std::runtime_error("Wagyu requires bounded integer grid commands");
      geometry.emplace_back(op,x,y);
    }
    coalesce_polygon(geometry,true);
    if (geometry.size() > maximum) throw std::runtime_error("Wagyu output exceeds vertex budget");
    if (geometry.empty()) return 0;
    auto result = static_cast<int64_t*>(std::malloc(geometry.size()*3*sizeof(int64_t)));
    if (!result) throw std::bad_alloc();
    for (size_t i = 0; i < geometry.size(); i++) {
      result[i*3] = geometry[i].op; result[i*3+1] = geometry[i].x; result[i*3+2] = geometry[i].y;
    }
    *output=result; *output_count=geometry.size(); return 0;
  } catch (const std::exception& failure) {
    std::snprintf(error,error_length,"%s",failure.what()); return 1;
  } catch (...) {
    std::snprintf(error,error_length,"Unknown Wagyu failure"); return 1;
  }
}
