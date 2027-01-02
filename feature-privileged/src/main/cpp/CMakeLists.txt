cmake_minimum_required(VERSION 3.22.1)
project(adb_pairing LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

include(CheckSymbolExists)
find_library(log-lib log)

set(BORINGSSL_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/third_party/boringssl")
set(BORINGSSL_ABI_DIR "${BORINGSSL_ROOT}/${ANDROID_ABI}")
set(BORINGSSL_INCLUDE_DIR "${BORINGSSL_ROOT}/include")

set(AOSP_PAIRING_DIR "${CMAKE_CURRENT_SOURCE_DIR}/third_party/aosp_pairing_auth")
set(AOSP_PAIRING_AUTH_SRC "${AOSP_PAIRING_DIR}/src/pairing_auth.cpp")
set(AOSP_AES_GCM_SRC "${AOSP_PAIRING_DIR}/src/aes_128_gcm.cpp")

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

set(PAIRING_SOURCES
    adb_pairing_jni.cpp
    pairing_client.cpp
)

set(HAVE_AOSP_PAIRING_AUTH 0)
if(EXISTS "${AOSP_PAIRING_AUTH_SRC}" AND EXISTS "${AOSP_PAIRING_DIR}/include/adb/pairing/pairing_auth.h")
    list(APPEND PAIRING_SOURCES "${AOSP_PAIRING_AUTH_SRC}")
    set(HAVE_AOSP_PAIRING_AUTH 1)
endif()

if(EXISTS "${AOSP_AES_GCM_SRC}" AND EXISTS "${AOSP_PAIRING_DIR}/include/adb/pairing/aes_128_gcm.h")
    list(APPEND PAIRING_SOURCES "${AOSP_AES_GCM_SRC}")
endif()

add_library(adb_pairing SHARED ${PAIRING_SOURCES})

set(SPAKE2_HEADER "")
if(EXISTS "${BORINGSSL_INCLUDE_DIR}/openssl/spake2.h")
    set(SPAKE2_HEADER "openssl/spake2.h")
elseif(EXISTS "${BORINGSSL_INCLUDE_DIR}/openssl/curve25519.h")
    set(SPAKE2_HEADER "openssl/curve25519.h")
endif()

set(HAVE_SPAKE2_SYMBOL 0)
if(SPAKE2_HEADER AND EXISTS "${BORINGSSL_ABI_DIR}/libcrypto.a")
    set(CMAKE_REQUIRED_INCLUDES "${BORINGSSL_INCLUDE_DIR}")
    set(CMAKE_REQUIRED_LIBRARIES "${BORINGSSL_ABI_DIR}/libcrypto.a")
    check_symbol_exists(SPAKE2_CTX_new "${SPAKE2_HEADER}" BORINGSSL_HAS_SPAKE2_CTX_NEW)
    unset(CMAKE_REQUIRED_LIBRARIES)
    unset(CMAKE_REQUIRED_INCLUDES)
    if(BORINGSSL_HAS_SPAKE2_CTX_NEW)
        set(HAVE_SPAKE2_SYMBOL 1)
    endif()
endif()

target_compile_definitions(adb_pairing PRIVATE
    HAVE_BORINGSSL_SPAKE2=${HAVE_SPAKE2_SYMBOL}
    HAVE_AOSP_PAIRING_AUTH=${HAVE_AOSP_PAIRING_AUTH}
)

target_include_directories(adb_pairing PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}"
    "${BORINGSSL_INCLUDE_DIR}"
    "${AOSP_PAIRING_DIR}/include"
)

target_link_libraries(adb_pairing PRIVATE
    boringssl::ssl_static
    boringssl::crypto_static
    ${log-lib}
)