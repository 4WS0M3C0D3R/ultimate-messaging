cmake_minimum_required(VERSION 3.22.1)
project(adb_pairing LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

find_library(log-lib log)

set(BORINGSSL_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/third_party/boringssl")
set(BORINGSSL_ABI_DIR "${BORINGSSL_ROOT}/${ANDROID_ABI}")
set(BORINGSSL_INCLUDE_DIR "${BORINGSSL_ROOT}/include")

add_library(boringssl::crypto_static STATIC IMPORTED)
set_target_properties(boringssl::crypto_static PROPERTIES
    IMPORTED_LOCATION "${BORINGSSL_ABI_DIR}/libcrypto.a"
    INTERFACE_INCLUDE_DIRECTORIES "${BORINGSSL_INCLUDE_DIR}"
)

add_library(boringssl::ssl_static STATIC IMPORTED)
set_target_properties(boringssl::ssl_static PROPERTIES
    IMPORTED_LOCATION "${BORINGSSL_ABI_DIR}/libssl.a"
    INTERFACE_INCLUDE_DIRECTORIES "${BORINGSSL_INCLUDE_DIR}"
)
set_property(TARGET boringssl::ssl_static APPEND PROPERTY
    INTERFACE_LINK_LIBRARIES boringssl::crypto_static
)

add_library(adb_pairing SHARED
    adb_pairing_jni.cpp
    pairing_client.cpp
)

if(EXISTS "${BORINGSSL_INCLUDE_DIR}/openssl/spake2.h")
    target_compile_definitions(adb_pairing PRIVATE HAVE_BORINGSSL_SPAKE2=1)
else()
    target_compile_definitions(adb_pairing PRIVATE HAVE_BORINGSSL_SPAKE2=0)
endif()

target_include_directories(adb_pairing PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}"
    "${BORINGSSL_INCLUDE_DIR}"
)

target_link_libraries(adb_pairing PRIVATE
    boringssl::ssl_static
    boringssl::crypto_static
    ${log-lib}
)