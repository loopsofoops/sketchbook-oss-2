cmake_minimum_required(VERSION 3.22.1)
project(sketch LANGUAGES C CXX)
include(FetchContent)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
foreach(opt BUILD_SHARED_LIBS tiff-tests tiff-tools tiff-contrib tiff-docs tiff-install cxx jpeg jbig lerc lzma zstd webp libdeflate)
    set(${opt} OFF CACHE BOOL "" FORCE)
endforeach()
set(tiff-static ON CACHE BOOL "" FORCE)
FetchContent_Declare(rastertiff
  URL https://download.osgeo.org/libtiff/tiff-4.7.2.tar.gz
  URL_HASH SHA256=672bd7d10aee4606171afb864f3570b83340f6a33e2c186dc0512f7145ffdf6a
  TLS_VERIFY ON)
FetchContent_MakeAvailable(rastertiff)
add_library(sketch SHARED ink.cpp)
target_compile_features(sketch PRIVATE cxx_std_20)
target_compile_options(sketch PRIVATE -Wall -Wextra -fvisibility=hidden $<$<CONFIG:Release,RelWithDebInfo>:-O3> $<$<CONFIG:Release,RelWithDebInfo>:-flto=thin>)
target_link_options(sketch PRIVATE "-Wl,--exclude-libs,ALL" "-Wl,-z,max-page-size=16384" $<$<CONFIG:Release,RelWithDebInfo>:-flto=thin>)
target_link_libraries(sketch PRIVATE TIFF::tiff jnigraphics z)

# Self-contained encoders when a vendor declines the exact canvas dimensions.
enable_language(ASM)
FetchContent_Declare(avcsrc
 URL https://codeload.github.com/cisco/openh264/tar.gz/refs/tags/v2.6.0
 URL_HASH SHA256=558544ad358283a7ab2930d69a9ceddf913f4a51ee9bf1bfb9e377322af81a69 TLS_VERIFY ON)
FetchContent_Declare(vpxsrc
 URL https://codeload.github.com/webmproject/libvpx/tar.gz/refs/tags/v1.15.2
 URL_HASH SHA256=26fcd3db88045dee380e581862a6ef106f49b74b6396ee95c2993a260b4636aa TLS_VERIFY ON)
FetchContent_MakeAvailable(avcsrc vpxsrc)
set(h ${avcsrc_SOURCE_DIR}/codec)
file(GLOB_RECURSE avccpp ${h}/common/src/*.cpp ${h}/processing/src/*.cpp ${h}/encoder/core/src/*.cpp ${h}/encoder/plus/src/*.cpp)
list(FILTER avccpp EXCLUDE REGEX "DllEntry.cpp")
file(GLOB avcasm ${h}/common/arm64/*.S ${h}/processing/src/arm64/*.S ${h}/encoder/core/arm64/*.S)
add_library(avcsoft STATIC ${avccpp} ${avcasm})
target_include_directories(avcsoft PUBLIC ${h}/api/wels PRIVATE ${h}/common/inc ${h}/common/arm64 ${h}/encoder/core/inc ${h}/encoder/plus/inc
 ${h}/processing/interface ${h}/processing/src/common ${h}/processing/src/adaptivequantization ${h}/processing/src/downsample ${h}/processing/src/scrolldetection ${h}/processing/src/vaacalc)
target_compile_definitions(avcsoft PRIVATE HAVE_NEON_AARCH64)
target_compile_options(avcsoft PRIVATE -O3 -w)
get_filename_component(llvm "${CMAKE_C_COMPILER}" DIRECTORY)
set(cross "${llvm}/aarch64-linux-android24-clang")
set(vdir "${CMAKE_CURRENT_BINARY_DIR}/vp8")
file(MAKE_DIRECTORY ${vdir})
add_custom_command(OUTPUT ${vdir}/libvpx.a
 COMMAND ${CMAKE_COMMAND} -E env CC=${cross} CXX=${cross}++ LD=${cross} AS=${cross} AR=${llvm}/llvm-ar NM=${llvm}/llvm-nm STRIP=${llvm}/llvm-strip RANLIB=${llvm}/llvm-ranlib
 sh ${vpxsrc_SOURCE_DIR}/configure --target=arm64-android-gcc --enable-pic --disable-examples --disable-tools --disable-unit-tests --disable-docs --disable-vp9 --disable-vp8-decoder --disable-runtime-cpu-detect --disable-neon-dotprod --disable-neon-i8mm --disable-sve --disable-sve2
 COMMAND make -j3 libvpx.a WORKING_DIRECTORY ${vdir} VERBATIM)
add_custom_target(vp8codec DEPENDS ${vdir}/libvpx.a)
add_dependencies(sketch vp8codec)
target_include_directories(sketch PRIVATE ${vpxsrc_SOURCE_DIR})
target_link_libraries(sketch PRIVATE avcsoft ${vdir}/libvpx.a log)
target_sources(sketch PRIVATE video.cpp)
