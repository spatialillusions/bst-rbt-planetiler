# Keep the upstream library filenames and map build paths for reproducible PE output.
cmake_path(NATIVE_PATH CMAKE_SOURCE_DIR NORMALIZE geos_source)
string(APPEND CMAKE_CXX_FLAGS " /experimental:deterministic \"/pathmap:${geos_source}=C:\\rbt-geos-source\"")
cmake_language(DEFER CALL target_link_options geos PRIVATE /Brepro)
cmake_language(DEFER CALL target_link_options geos_c PRIVATE /Brepro)
