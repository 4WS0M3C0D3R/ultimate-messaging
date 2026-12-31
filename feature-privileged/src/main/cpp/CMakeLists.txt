cmake_minimum_required(VERSION 3.22.1)
project(adb_pairing LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Point BORINGSSL_ROOT at a prebuilt or source-checked-out BoringSSL tree containing:
#   ${BORINGSSL_ROOT}/include/openssl/*.h
#   ${BORINGSSL_ROOT}/${ANDROID_ABI}/libcrypto.a
#   ${BORINGSSL_ROOT}/${ANDROID_ABI}/libssl.a
set(BORINGSSL_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/third_party/boringssl" CACHE PATH "BoringSSL root")

add_library(adb_pairing SHARED
    adb_pairing_jni.cpp
    pairing_client.cpp
)

target_include_directories(adb_pairing PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}"
    "${BORINGSSL_ROOT}/include"
)

set(BSSL_CRYPTO_LIB "${BORINGSSL_ROOT}/${ANDROID_ABI}/libcrypto.a")
set(BSSL_SSL_LIB "${BORINGSSL_ROOT}/${ANDROID_ABI}/libssl.a")

if(NOT EXISTS "${BSSL_CRYPTO_LIB}")
    message(FATAL_ERROR "Missing BoringSSL archive: ${BSSL_CRYPTO_LIB}")
endif()
if(NOT EXISTS "${BSSL_SSL_LIB}")
    message(FATAL_ERROR "Missing BoringSSL archive: ${BSSL_SSL_LIB}")
endif()

add_library(bssl_crypto STATIC IMPORTED)
set_target_properties(bssl_crypto PROPERTIES
    IMPORTED_LOCATION "${BSSL_CRYPTO_LIB}"
)

add_library(bssl_ssl STATIC IMPORTED)
set_target_properties(bssl_ssl PROPERTIES
    IMPORTED_LOCATION "${BSSL_SSL_LIB}"
)

find_library(log-lib log)

target_link_libraries(adb_pairing PRIVATE
    bssl_ssl
    bssl_crypto
    ${log-lib}
)