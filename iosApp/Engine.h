#pragma once
#include <stdint.h>
// The extensions' engine: Java inside the app, as iPhones start no processes of their own.
// Answers and events come on threads of the engine's.
typedef void (*engine_answer)(int64_t token, const char *json);
typedef void (*engine_event)(const char *json);
void engine_listen(engine_answer answer, engine_event event);
void engine_ask(int64_t token, const char *json, const char *data_dir);
