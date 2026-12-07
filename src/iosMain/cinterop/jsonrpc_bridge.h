#ifndef JSONRPC_BRIDGE_H
#define JSONRPC_BRIDGE_H

#include <stdint.h>
#include <stddef.h>

void *jsonrpc_client_connect(const char *options_json, char **error_out);
void *jsonrpc_binary_exchange_create(void *client, const uint8_t *payload, size_t length, char **error_out);
int32_t jsonrpc_binary_exchange_execute(void *exchange, uint8_t **data_out, size_t *length_out, char **error_out);
void jsonrpc_binary_exchange_cancel(void *exchange);
void jsonrpc_binary_exchange_release(void *exchange);
void jsonrpc_bytes_free(uint8_t *value);
char *jsonrpc_client_call(void *client, const char *method, const char *params_json, char **error_out);
char *jsonrpc_client_take_liveness_log(void *client, char **error_out);
int32_t jsonrpc_client_supports_incoming(void *client);
int32_t jsonrpc_client_receive_incoming(void *client, uint64_t timeout_ms, char **message_out, char **error_out);
int32_t jsonrpc_client_notify(void *client, const char *method, const char *params_json, char **error_out);
int32_t jsonrpc_client_transport_ping(void *client, char **error_out);
int32_t jsonrpc_client_transport_ping_with_timeout(void *client, uint64_t timeout_ms, char **error_out);
int32_t jsonrpc_client_restore_connection(void *client, uint64_t timeout_ms, char **error_out);
int32_t jsonrpc_client_set_ping_frequency(void *client, uint64_t frequency_ms, char **error_out);
int32_t jsonrpc_client_set_max_missed_pongs(void *client, uint32_t count, char **error_out);
int32_t jsonrpc_client_set_request_timeout(void *client, uint64_t timeout_ms, char **error_out);
int32_t jsonrpc_client_disconnect(void *client, char **error_out);
void jsonrpc_client_release(void *client);
void jsonrpc_string_free(char *value);

#endif
