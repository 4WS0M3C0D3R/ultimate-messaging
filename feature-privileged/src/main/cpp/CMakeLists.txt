cmake_minimum_required(VERSION 3.22.1)
project(adb_pairing LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

find_package(boringssl REQUIRED CONFIG)
find_library(log-lib log)

set(BORINGSSL_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/third_party/boringssl")

add_library(adb_pairing SHARED
    adb_pairing_jni.cpp
    pairing_client.cpp
)

if(EXISTS "${BORINGSSL_ROOT}/include/openssl/spake2.h")
    target_compile_definitions(adb_pairing PRIVATE HAVE_BORINGSSL_SPAKE2=1)
else()
    target_compile_definitions(adb_pairing PRIVATE HAVE_BORINGSSL_SPAKE2=0)
endif()

target_include_directories(adb_pairing PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}"
)

target_link_libraries(adb_pairing PRIVATE
    boringssl::ssl_static
    boringssl::crypto_static
    ${log-lib}
)