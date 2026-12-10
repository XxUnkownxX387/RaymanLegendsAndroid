cmake_minimum_required(VERSION 3.22)

project(rlport_app LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Le code natif vit dans runtime/ à la racine du dépôt ; app/ n'est qu'un point d'entrée.
add_subdirectory(
    "${CMAKE_CURRENT_SOURCE_DIR}/../../../../runtime"
    "${CMAKE_CURRENT_BINARY_DIR}/runtime"
)
