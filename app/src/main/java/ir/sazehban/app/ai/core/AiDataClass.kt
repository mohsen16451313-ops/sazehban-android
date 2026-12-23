package ir.sazehban.app.ai.core

/** Local data sensitivity labels used by the on-device workforce planner. */
enum class AiDataClass {
    PUBLIC,
    PROJECT_INTERNAL,
    FINANCIAL,
    PERSONAL,
    CONFIDENTIAL
}
