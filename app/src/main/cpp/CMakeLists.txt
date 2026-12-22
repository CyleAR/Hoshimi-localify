
# For more information about using CMake with Android Studio, read the
# documentation: https://d.android.com/studio/projects/add-native-code.html.
# For more examples on how to use CMake, see https://github.com/android/ndk-samples.

# Sets the minimum CMake version required for this project.
cmake_minimum_required(VERSION 3.22.1)

# Declares the project name. The project name can be accessed via ${ PROJECT_NAME},
# Since this is the top level CMakeLists.txt, the project name is also accessible
# with ${CMAKE_PROJECT_NAME} (both CMake variables are in-sync within the top level
# build script scope).
project(HoshimiLocalify)

add_compile_options(-fdeclspec)
add_compile_options(-Wno-undefined-bool-conversion)
set(CMAKE_CXX_STANDARD 23)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} -std=c++23")

find_package(xdl REQUIRED CONFIG)
find_package(shadowhook REQUIRED CONFIG)

# Creates and names a library, sets it as either STATIC
# or SHARED, and provides the relative paths to its source code.
# You can define multiple libraries, and CMake builds them for you.
# Gradle automatically packages shared libraries with your APK.
#
# In this top level CMakeLists.txt, ${CMAKE_PROJECT_NAME} is used to define
# the target library name; in the sub-module's CMakeLists.txt, ${PROJECT_NAME}
# is preferred for the same purpose.
#
# In order to load a library into your app from Java/Kotlin, you must call
# System.loadLibrary() and pass the name of the library defined here;
# for GameActivity/NativeActivity derived applications, the same library name must be
# used in the AndroidManifest.xml file.
add_library(${CMAKE_PROJECT_NAME} SHARED
    # List C/C++ source files with relative paths to this CMakeLists.txt.
        libHoshimiLocalify.cpp
        HoshimiLocalify/Plugin.cpp
        HoshimiLocalify/Hook.cpp
        HoshimiLocalify/LiveSeek.cpp
        HoshimiLocalify/PrivateServer.cpp
        HoshimiLocalify/PrivateServerCert.cpp
        HoshimiLocalify/PhotoRequests.cpp
        HoshimiLocalify/Log.cpp
        HoshimiLocalify/Misc.cpp
        HoshimiLocalify/Local.cpp
        HoshimiLocalify/MasterLocal.cpp
        HoshimiLocalify/camera/baseCamera.cpp
        HoshimiLocalify/camera/camera.cpp
        HoshimiLocalify/config/Config.cpp
        HoshimiLocalify/string_parser/StringParser.cpp
        HoshimiLocalify/string_parser/DictionaryPatterns.cpp
        )

# Embedded into Hook.cpp with .incbin.
set(DASH_FONT_BUNDLE "${CMAKE_SOURCE_DIR}/HoshimiLocalify/font/dashfont.bundle")
set_source_files_properties(HoshimiLocalify/Hook.cpp PROPERTIES
        COMPILE_DEFINITIONS "HOSHIMI_DASH_FONT_BUNDLE=\"${DASH_FONT_BUNDLE}\""
        OBJECT_DEPENDS "${DASH_FONT_BUNDLE}")

target_link_libraries(${CMAKE_PROJECT_NAME} xdl::xdl)
target_link_libraries(${CMAKE_PROJECT_NAME} shadowhook::shadowhook)

include_directories(HoshimiLocalify)
include_directories(${CMAKE_SOURCE_DIR}/deps)

set(FMT_DIR "${CMAKE_SOURCE_DIR}/deps/fmt-11.0.2")
include_directories(${FMT_DIR}/include)
add_library(fmt STATIC ${FMT_DIR}/src/format.cc)

# Specifies libraries CMake should link to your target library. You
# can link libraries from various origins, such as libraries defined in this
# build script, prebuilt third-party libraries, or Android system libraries.
target_link_libraries(${CMAKE_PROJECT_NAME}
    # List libraries link to the target library
    android
    log
    fmt)

target_compile_features(${CMAKE_PROJECT_NAME} PRIVATE cxx_std_23)
