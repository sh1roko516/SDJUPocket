cmake_minimum_required(VERSION 3.22.1)
project(pocket_compute LANGUAGES C)

set(version "2026-06-04")
set(archive "${CMAKE_CURRENT_SOURCE_DIR}/../../../../vendor/quickjs/quickjs-${version}.tar.xz")
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${archive}")
file(SHA256 "${archive}" digest)
if(NOT digest STREQUAL "b376e839b322978313d929fd20663b11ba58b75df5a46c126dd19ea2fa70ad2a")
    message(FATAL_ERROR "Unexpected QuickJS archive")
endif()
file(ARCHIVE_EXTRACT INPUT "${archive}" DESTINATION "${CMAKE_CURRENT_BINARY_DIR}")
set(qjs "${CMAKE_CURRENT_BINARY_DIR}/quickjs-${version}")
add_library(pocket_compute SHARED
    engine.c
    "${qjs}/quickjs.c"
    "${qjs}/dtoa.c"
    "${qjs}/libregexp.c"
    "${qjs}/libunicode.c"
    "${qjs}/cutils.c")
target_include_directories(pocket_compute PRIVATE "${qjs}")
target_compile_definitions(pocket_compute PRIVATE _GNU_SOURCE CONFIG_VERSION="${version}")
target_compile_options(pocket_compute PRIVATE -fvisibility=hidden -ffunction-sections -fdata-sections)
target_link_options(pocket_compute PRIVATE -Wl,-z,max-page-size=16384 -Wl,--gc-sections -Wl,--exclude-libs,ALL)
target_link_libraries(pocket_compute PRIVATE m)
