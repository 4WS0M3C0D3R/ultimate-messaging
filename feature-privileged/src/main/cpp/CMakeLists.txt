cmake_minimum_required(VERSION 3.22.1)
project(adb_pairing LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Expected BoringSSL layout under BORINGSSL_ROOT:
#   ${BORINGSSL_ROOT}/include/openssl/spake2.h (and ssl.h, crypto.h, hkdf.h, aead.h)
#   ${BORINGSSL_ROOT}/${ANDROID_ABI}/libcrypto.a
#   ${BORINGSSL_ROOT}/${ANDROID_ABI}/libssl.a
set(BORINGSSL_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/third_party/boringssl" CACHE PATH "BoringSSL root")

set(BSSL_INCLUDE_DIR "${BORINGSSL_ROOT}/include")
set(BSSL_CRYPTO_LIB "${BORINGSSL_ROOT}/${ANDROID_ABI}/libcrypto.a")
set(BSSL_SSL_LIB "${BORINGSSL_ROOT}/${ANDROID_ABI}/libssl.a")

if(NOT EXISTS "${BSSL_INCLUDE_DIR}/openssl/ssl.h")
    message(FATAL_ERROR "Missing BoringSSL headers at: ${BSSL_INCLUDE_DIR}/openssl/ssl.h")
endif()
if(NOT EXISTS "${BSSL_INCLUDE_DIR}/openssl/spake2.h")
    message(FATAL_ERROR
        "Missing BoringSSL SPAKE2 header at: ${BSSL_INCLUDE_DIR}/openssl/spake2.h. "
        "OpenSSL does not provide spake2.h; supply a BoringSSL build with SPAKE2 enabled."
    )
endif()
if(NOT EXISTS "${BSSL_CRYPTO_LIB}")
    message(FATAL_ERROR "Missing BoringSSL archive: ${BSSL_CRYPTO_LIB}")
endif()
if(NOT EXISTS "${BSSL_SSL_LIB}")
    message(FATAL_ERROR "Missing BoringSSL archive: ${BSSL_SSL_LIB}")
endif()

add_library(adb_pairing SHARED
    adb_pairing_jni.cpp
    pairing_client.cpp
)

target_include_directories(adb_pairing PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}"
    "${BSSL_INCLUDE_DIR}"
)

target_compile_definitions(adb_pairing PRIVATE
    ADB_PAIRING_HAS_SPAKE2=1
)

add_library(bssl_ssl STATIC IMPORTED)
set_target_properties(bssl_ssl PROPERTIES
    IMPORTED_LOCATION "${BSSL_SSL_LIB}"
)

add_library(bssl_crypto STATIC IMPORTED)
set_target_properties(bssl_crypto PROPERTIES
    IMPORTED_LOCATION "${BSSL_CRYPTO_LIB}"
)

find_library(log-lib log)

# Link libssl before libcrypto; wrap archives so BoringSSL symbols resolve cleanly.
target_link_libraries(adb_pairing PRIVATE
    -Wl,--whole-archive
    bssl_ssl
    bssl_crypto
    -Wl,--no-whole-archive
    ${log-lib}
)