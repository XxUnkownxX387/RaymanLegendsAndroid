cmake_minimum_required(VERSION 3.22)

project(rl_runtime LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(rl_runtime SHARED
    vulkan/hello_vulkan.cpp
    jni/android_bridge.cpp
)

target_include_directories(rl_runtime PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}")

target_compile_definitions(rl_runtime PRIVATE VK_USE_PLATFORM_ANDROID_KHR)

# Les structs Vulkan sont initialisés champ par champ (sType + champs utiles) :
# le warning -Wextra associé est du bruit, pas un défaut.
target_compile_options(rl_runtime PRIVATE -Wall -Wextra -Wno-missing-field-initializers)

target_link_libraries(rl_runtime
    android
    log
    vulkan
)
