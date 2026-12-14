# GDAL already loads the standard GEOS filenames. Give the preparation build a
# separate linker identity while keeping the imports of the installed VC runtime.
# Map paths without replacing the MSVC defaults, including exception unwinding.
cmake_path(NATIVE_PATH CMAKE_SOURCE_DIR NORMALIZE geos_source)
string(APPEND CMAKE_CXX_FLAGS " /experimental:deterministic \"/pathmap:${geos_source}=C:\\rbt-geos-source\"")
cmake_language(DEFER CALL set_target_properties geos PROPERTIES OUTPUT_NAME rbt_abt_geos_3141)
cmake_language(DEFER CALL set_target_properties geos_c PROPERTIES OUTPUT_NAME rbt_abt_geos_c_3141)
cmake_language(DEFER CALL target_link_options geos PRIVATE /Brepro)
cmake_language(DEFER CALL target_link_options geos_c PRIVATE /Brepro)
