cmake_minimum_required(VERSION 3.22.1)
project(aom_native LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

option(AOM_BUILD_TESTS "Build host C++ unit tests" OFF)
option(AOM_ENABLE_SANITIZERS "Enable ASan + UBSan for host tests" OFF)

set(AOM_WARN_FLAGS
    -Wall
    -Wextra
    -Werror
    -Wshadow
    -Wconversion
    -Wsign-conversion
    -Wformat=2
    -fno-exceptions
)

add_library(aom_core STATIC
    src/stats.cpp
    src/probe.cpp
)
target_include_directories(aom_core PUBLIC include)
target_compile_options(aom_core PRIVATE ${AOM_WARN_FLAGS})

if(ANDROID)
    add_library(aom_jni SHARED
        src/jni_bridge.cpp
    )
    target_link_libraries(aom_jni PRIVATE aom_core log)
    target_compile_options(aom_jni PRIVATE ${AOM_WARN_FLAGS})
    # 16 KB page-size alignment for Android 15+ compatibility
    target_link_options(aom_jni PRIVATE "-Wl,-z,max-page-size=16384")
endif()

if(AOM_BUILD_TESTS)
    enable_testing()
    add_executable(aom_native_tests
        tests/test_native.cpp
    )
    target_link_libraries(aom_native_tests PRIVATE aom_core)
    target_compile_options(aom_native_tests PRIVATE ${AOM_WARN_FLAGS})
    if(AOM_ENABLE_SANITIZERS)
        target_compile_options(aom_core PRIVATE -fsanitize=address,undefined -fno-omit-frame-pointer -g)
        target_compile_options(aom_native_tests PRIVATE -fsanitize=address,undefined -fno-omit-frame-pointer -g)
        target_link_options(aom_native_tests PRIVATE -fsanitize=address,undefined)
    endif()
    add_test(NAME aom_native_tests COMMAND aom_native_tests)
endif()
