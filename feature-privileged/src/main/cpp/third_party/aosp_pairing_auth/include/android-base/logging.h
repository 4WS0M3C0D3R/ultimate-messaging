#pragma once

#include <android/log.h>
#include <cstdlib>
#include <sstream>

namespace android::base {

enum LogSeverity { VERBOSE, DEBUG, INFO, WARNING, ERROR, FATAL };

class LogMessage {
public:
    LogMessage(const char* file, unsigned int line, LogSeverity severity)
        : file_(file), line_(line), severity_(severity) {}

    ~LogMessage() {
        const int prio = (severity_ >= ERROR) ? ANDROID_LOG_ERROR : ANDROID_LOG_INFO;
        __android_log_print(prio, "AdbPairingAosp", "%s:%u: %s", file_, line_, stream_.str().c_str());
        if (severity_ == FATAL) {
            std::abort();
        }
    }

    std::ostream& stream() { return stream_; }

private:
    const char* file_;
    unsigned int line_;
    LogSeverity severity_;
    std::ostringstream stream_;
};

}  // namespace android::base

#define LOG(severity) \
    ::android::base::LogMessage(__FILE__, __LINE__, ::android::base::severity).stream()

#define CHECK(x) \
    if (!(x)) ::android::base::LogMessage(__FILE__, __LINE__, ::android::base::FATAL).stream() \
        << "Check failed: " #x " "

#define CHECK_OP(a, b, op) \
    if (!((a) op (b))) \
        ::android::base::LogMessage(__FILE__, __LINE__, ::android::base::FATAL).stream() \
            << "Check failed: " #a " " #op " " #b " "

#define CHECK_EQ(a, b) CHECK_OP(a, b, ==)
#define CHECK_NE(a, b) CHECK_OP(a, b, !=)
#define CHECK_GT(a, b) CHECK_OP(a, b, >)
#define CHECK_GE(a, b) CHECK_OP(a, b, >=)
#define CHECK_LT(a, b) CHECK_OP(a, b, <)
#define CHECK_LE(a, b) CHECK_OP(a, b, <=)