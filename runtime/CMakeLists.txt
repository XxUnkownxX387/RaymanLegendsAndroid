# Two shared libraries (SHARED, the CMake keyword): the runtime's base sources are common to both
# (rl_runtime, librl_runtime.so, loaded by MainActivity: System.loadLibrary("rl_runtime"); main, libmain.so,
# the SDL entry SDLActivity runs: main() becomes SDL_main under __ANDROID__). rl_runtime keeps only the
# diagnostic sources of origin/main (the JNI bridge, runtime/jni/android_bridge.cpp, Java_com_raylegends_beta_MainActivity_nativeStart/nativeStop,
# and the HelloVulkan probe, runtime/vulkan/hello_vulkan.cpp); the engine (SDL, imgui, hle, ui) lives in main only.
# main adds the base sources, main.c and the Android platform
# (runtime/platform/android.c, android_voice_opus.c, android/common/guest_window.c).
# The sources left out (runtime/ui/launcher.mm, runtime/hle/movie.c, runtime/nvn/vulkan/s2nsr.c, s2nfg.c,
# npu_client.c, the lsfg/ .c) are replaced by stubs: runtime/ui/launcher_stub.mm, runtime/nvn/vulkan/stubs_npu.c
# and runtime/nvn/vulkan/nolsfg/lsfg_stub.c; the s2nfg/s2nsr symbols they used to declare are in nlsfg_stub.h
# (device.c and exec.c include it instead of "s2nfg.h" / "s2nsr.h").
cmake_minimum_required(VERSION 3.22)
project(rl_runtime C CXX ASM)

set(R ${CMAKE_CURRENT_SOURCE_DIR}/..)
get_filename_component(R ${R} ABSOLUTE)
set(DEPS ${R}/android/deps/out)                        # android/deps/build_deps.sh
if(NOT EXISTS ${DEPS}/lib/libSDL3.so)
    message(FATAL_ERROR "run android/deps/build_deps.sh first")
endif()
if(NOT RLG1_GEN_DIR)
    message(FATAL_ERROR "RLG1_GEN_DIR (the Gradle build's generated files: smaa_hlsl.inc) is not set")
endif()

include(${R}/android/gamelib_id.cmake)  # (GAMELIB_ID: the same as the game code's id, android/gamelib)
message(STATUS "GAMELIB_ID ${GAMELIB_ID}")

add_subdirectory(${R}/third_party/libadrenotools ${CMAKE_BINARY_DIR}/adrenotools)
# Qualcomm's custom drivers (891.x) on Android 15: an API 36 Binder symbol they import, defined in the driver's namespace
# (android/common/adreno_binder_compat.c; -z global so the driver's libraries find it, with a version script so
# linkernsbypass's android_get_exported_namespace data symbol is kept local and doesn't shadow bionic on Android 11, #790)
target_sources(hook_impl PRIVATE ${R}/android/common/adreno_binder_compat.c)
target_link_options(hook_impl PRIVATE -z global -Wl,--version-script=${R}/android/common/hook_impl.map)

add_library(SDL3 SHARED IMPORTED)
set_target_properties(SDL3 PROPERTIES IMPORTED_LOCATION ${DEPS}/lib/libSDL3.so)
add_library(shaderc_shared SHARED IMPORTED)
set_target_properties(shaderc_shared PROPERTIES IMPORTED_LOCATION ${DEPS}/lib/libshaderc_shared.so)

add_library(coop_opus STATIC IMPORTED)
set_target_properties(coop_opus PROPERTIES IMPORTED_LOCATION "${DEPS}/lib/libopus.a")

# ---- sources communes (liste explicite; les fichiers exclus sont laissés de côté, remplacés par des stubs)
# runtime de base.

set(RT_C
    ${R}/runtime/audio_tap.c ${R}/runtime/bnp.c ${R}/runtime/bnp_7z.c ${R}/runtime/bnp_parse.c ${R}/runtime/cheatreloc.c  ${R}/runtime/cheatvm.c ${R}/runtime/codemods.c ${R}/runtime/coop.c ${R}/runtime/coop_net.c  ${R}/runtime/coop_overlay.c ${R}/runtime/coop_save.c ${R}/runtime/coop_session.c ${R}/runtime/dispatch.c  ${R}/runtime/fnprof.c ${R}/runtime/frame_diag.c ${R}/runtime/gamebuild.c ${R}/runtime/gamelib.c ${R}/runtime/ipc.c  ${R}/runtime/kernel.c ${R}/runtime/loader.c ${R}/runtime/mods.c ${R}/runtime/msbt.c  ${R}/runtime/native.c ${R}/runtime/paths.c ${R}/runtime/rl_formats.c ${R}/runtime/romfs_build.c  ${R}/runtime/save_journal.c ${R}/runtime/settings.c ${R}/runtime/watch_map.c
)
set(RT_HLE_C
    ${R}/runtime/hle/benchmark.c ${R}/runtime/hle/benchmark_trace.c ${R}/runtime/hle/bindings.c ${R}/runtime/hle/framepace.c  ${R}/runtime/hle/fs_open.c ${R}/runtime/hle/game.c ${R}/runtime/hle/gdt_runes.c ${R}/runtime/hle/input.c ${R}/runtime/hle/motion.c  ${R}/runtime/hle/movie_stub.c ${R}/runtime/hle/nvn_boot.c ${R}/runtime/hle/opus.c ${R}/runtime/hle/pl.c ${R}/runtime/hle/pouch.c  ${R}/runtime/hle/setjmp.c ${R}/runtime/hle/swkbd.c ${R}/runtime/hle/touch_cam.c ${R}/runtime/hle/vi.c  ${R}/runtime/hle/widescreen.c
)
set(RT_SVC_C
    ${R}/runtime/services/acc.c ${R}/runtime/services/am.c ${R}/runtime/services/audio.c ${R}/runtime/services/friend.c  ${R}/runtime/services/fs.c ${R}/runtime/services/hid_set.c ${R}/runtime/services/misc.c ${R}/runtime/services/nfp.c  ${R}/runtime/services/nifm.c ${R}/runtime/services/time.c
)
set(RT_NVN_C
    ${R}/runtime/nvn/astc.c ${R}/runtime/nvn/bc1_astc.c ${R}/runtime/nvn/bc_eac.c ${R}/runtime/nvn/cmdbuf.c  ${R}/runtime/nvn/formats.c ${R}/runtime/nvn/objects.c ${R}/runtime/nvn/output_scale.c ${R}/runtime/nvn/smaa_data.c  ${R}/runtime/nvn/tegra.c ${R}/runtime/nvn/texpatch.c
)
set(RT_MAXWELL_C ${R}/runtime/nvn/maxwell/translate.c)
set(RT_VULK_C
    ${R}/runtime/nvn/vulkan/android_driver.c ${R}/runtime/nvn/vulkan/async.c ${R}/runtime/nvn/vulkan/device.c ${R}/runtime/nvn/vulkan/exec.c  ${R}/runtime/nvn/vulkan/gpu_floor.c ${R}/runtime/nvn/vulkan/memfd_probe.c ${R}/runtime/nvn/vulkan/rpcompat.c ${R}/runtime/nvn/vulkan/shaders.c  ${R}/runtime/nvn/vulkan/textures.c ${R}/runtime/nvn/vulkan/timing_trace.c ${R}/runtime/nvn/vulkan/watchdog.c  ${R}/runtime/nvn/vulkan/nolsfg/lsfg_stub.c ${R}/runtime/nvn/vulkan/stubs_npu.c
)
set(RT_UI_MM
    ${R}/runtime/ui/controls_ui.mm ${R}/runtime/ui/coop_draw.mm ${R}/runtime/ui/coop_menu.mm ${R}/runtime/ui/i18n.mm  ${R}/runtime/ui/menu.mm ${R}/runtime/ui/mods_tab.mm ${R}/runtime/ui/option_rows.mm ${R}/runtime/ui/osk.mm  ${R}/runtime/ui/perf_overlay.mm ${R}/runtime/ui/touch_controls.mm ${R}/runtime/ui/ui_theme.mm  ${R}/runtime/ui/launcher_stub.mm
)
set(RT_CPP
    ${R}/runtime/nvn/vulkan/imgui_glue.cpp ${R}/runtime/nvn/vulkan/vma.cpp
)
set(RT_AS
    ${R}/runtime/native_gate.S ${R}/runtime/tlsdesc.S
)
set(RT_BASE ${RT_C} ${RT_HLE_C} ${RT_SVC_C} ${RT_NVN_C} ${RT_MAXWELL_C} ${RT_VULK_C} ${RT_UI_MM} ${RT_CPP} ${RT_AS})

set(RL_EXTRA
    ${R}/runtime/jni/android_bridge.cpp ${R}/runtime/vulkan/hello_vulkan.cpp
)
set(MAIN_EXTRA
    ${R}/runtime/main.c ${R}/runtime/platform/android.c ${R}/runtime/platform/android_voice_opus.c ${R}/android/common/guest_window.c
)

# volk.c: the Vulkan function loading (vk.h includes <volk.h> on Android)
set(VOLTK_SRC ${DEPS}/volk/volk.c)

# BCML mods (.bnp, 7z archives: runtime/bnp_7z.c): the LZMA SDK's 7z reader (third_party/lzma, public domain)
set(LZMA ${R}/third_party/lzma)
set(LZMA_SRC
    ${LZMA}/7zAlloc.c ${LZMA}/7zArcIn.c ${LZMA}/7zBuf.c ${LZMA}/7zCrc.c ${LZMA}/7zCrcOpt.c ${LZMA}/7zDec.c
    ${LZMA}/7zFile.c ${LZMA}/7zStream.c ${LZMA}/Bcj2.c ${LZMA}/Bra.c ${LZMA}/Bra86.c ${LZMA}/BraIA64.c
    ${LZMA}/CpuArch.c ${LZMA}/Delta.c ${LZMA}/Lzma2Dec.c ${LZMA}/LzmaDec.c)
set_source_files_properties(${R}/runtime/bnp_7z.c PROPERTIES INCLUDE_DIRECTORIES ${LZMA})

set(IMGUI ${R}/third_party/imgui)
set(IMGUI_SRC
    ${IMGUI}/imgui.cpp ${IMGUI}/imgui_draw.cpp ${IMGUI}/imgui_tables.cpp ${IMGUI}/imgui_widgets.cpp
    ${IMGUI}/backends/imgui_impl_sdl3.cpp ${IMGUI}/backends/imgui_impl_vulkan.cpp)

# the UI sources are plain C++ (compiled as C++ on Android)
set_source_files_properties(${RT_UI_MM} PROPERTIES LANGUAGE CXX COMPILE_OPTIONS "-xc++")
set_source_files_properties(${R}/runtime/gamelib.c PROPERTIES COMPILE_DEFINITIONS "GAMELIB_ID=\"${GAMELIB_ID}\"")
set_source_files_properties(${R}/runtime/gamebuild.c PROPERTIES COMPILE_DEFINITIONS "GAMELIB_ID=\"${GAMELIB_ID}\"")

# the benchmark's report names the commit this build came from (asked on every build, benchmark_commit.cmake)
add_custom_target(benchmark_commit BYPRODUCTS ${CMAKE_BINARY_DIR}/benchmark/benchmark_commit.h
    COMMAND ${CMAKE_COMMAND} -DR=${R} -DOUT=${CMAKE_BINARY_DIR}/benchmark/benchmark_commit.h -P ${CMAKE_CURRENT_LIST_DIR}/benchmark_commit.cmake VERBATIM)

# rl_runtime: only the diagnostic sources of origin/main (the JNI bridge of MainActivity,
# the HelloVulkan probe) + volk.c (the Vulkan function loader); the engine (SDL, imgui, hle, ui)
# lives in main only.
add_library(rl_runtime SHARED ${RL_EXTRA} ${VOLTK_SRC})
# main: the base sources + main.c (the SDL entry) and the Android platform (GameActivity JNI, the voice JNI).
add_library(main SHARED ${RT_BASE} ${MAIN_EXTRA} ${VOLTK_SRC} ${LZMA_SRC} ${IMGUI_SRC})

# include dirs and compile definitions; VK_NO_PROTOTYPES is off for rl_runtime (hello_vulkan.cpp
# needs the Vulkan prototypes) and on for main (the engine's sources use volk)
set(RL_INCLUDE_DIRS ${R}/runtime ${R}/runtime/nvn ${IMGUI} ${IMGUI}/backends ${DEPS}/include
                       ${DEPS}/volk ${RLG1_GEN_DIR} ${R}/third_party/smaa/Textures ${R}/android/common
                       ${R}/runtime/nvn/vulkan ${R}/third_party/libadrenotools/include)
set(RL_DEFS VK_USE_PLATFORM_ANDROID_KHR IMGUI_IMPL_VULKAN_USE_VOLK
               VMA_STATIC_VULKAN_FUNCTIONS=0 VMA_DYNAMIC_VULKAN_FUNCTIONS=1 LARECOMP_NO_FFMPEG)
set(RL_BENCHMARK_INC ${CMAKE_BINARY_DIR}/benchmark)
target_include_directories(rl_runtime PRIVATE ${RL_INCLUDE_DIRS} ${RL_BENCHMARK_INC})
target_include_directories(main PRIVATE ${RL_INCLUDE_DIRS} ${RL_BENCHMARK_INC})
target_compile_definitions(rl_runtime PRIVATE ${RL_DEFS})
target_compile_definitions(main PRIVATE ${RL_DEFS} VK_NO_PROTOTYPES)
# -O2 -g whatever the Gradle build type (the Android runtime optimization flags): a debug build left the runtime at -O0, about half of the
# game thread's time
target_compile_options(rl_runtime PRIVATE -O2 -g -fno-strict-aliasing -Wall -Wno-unused-function -Wno-format
    $<$<COMPILE_LANGUAGE:CXX>:-std=c++17>)
target_compile_options(main PRIVATE -O2 -g -fno-strict-aliasing -Wall -Wno-unused-function -Wno-format
    $<$<COMPILE_LANGUAGE:CXX>:-std=c++17>)
target_link_libraries(rl_runtime PRIVATE android log dl m)
target_link_libraries(main PRIVATE SDL3 shaderc_shared adrenotools coop_opus android log dl m)
# (runtime/hle.h, ipc.h, main.c: tables in named sections found through __start_ / __stop_ symbols)
target_link_options(main PRIVATE -Wl,-z,nostart-stop-gc)
add_dependencies(rl_runtime benchmark_commit)
add_dependencies(main benchmark_commit)
