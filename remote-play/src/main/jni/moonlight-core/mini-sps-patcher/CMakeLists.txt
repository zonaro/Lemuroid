cmake_minimum_required(VERSION 3.10...3.31)
project(mini-sps-patcher C)

add_library(mini-sps-patcher
    sps_patcher.c
    h264bitstream/h264_nal.c
    h264bitstream/h264_stream.c
)

set_target_properties(mini-sps-patcher PROPERTIES
    C_STANDARD 99
    C_STANDARD_REQUIRED ON
    C_VISIBILITY_PRESET hidden
    POSITION_INDEPENDENT_CODE ON
)

if(BUILD_SHARED_LIBS)
    target_compile_definitions(mini-sps-patcher
        PUBLIC MINI_SPS_PATCHER_SHARED
        PRIVATE MINI_SPS_PATCHER_BUILDING
    )
endif()

target_include_directories(mini-sps-patcher PUBLIC
    ${CMAKE_CURRENT_SOURCE_DIR}
)
