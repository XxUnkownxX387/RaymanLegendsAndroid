// nifm:u (Nintendo Integrated Framework user service): the offline behaviour the
// sdk's nn::nifm::RequestClient needs - no connection is ever made.
// IStaticService: cmd 4 CreateGeneralServiceOld, cmd 5 CreateGeneralService (PID + u64) -> IGeneralService
// IGeneralService: cmd 1 GetClientId, cmd 4 CreateRequest -> IRequest, cmd 21 IsAnyInternetRequestAccepted (false)
// IRequest: cmd 0 GetRequestState (1: not submitted or error), cmd 1 GetResult (error "no network"),
//           cmd 2 GetSystemEventReadableHandles (2 events), cmd 3 Cancel, cmd 4 Submit (never connects)
// Unknown commands are explicit errors, not "ok".
#include <stdint.h>

#include "../hle.h"
#include "../ipc.h"

#define NIFM_UNKNOWN_CMD 0xE401u

static void i_general_service(Service *s, IpcReq *req, IpcResp *resp);
static void i_request(Service *s, IpcReq *req, IpcResp *resp);

static uint32_t new_event_handle(void) {
    uint32_t w, r;
    kernel_create_event_pair(&w, &r);
    return r;
}

static void nifm_unknown(Service *s, IpcReq *req, IpcResp *resp) {
    (void)s; (void)req;
    LOG("[nifm] cmd %u: unknown command\n", req->cmd);
    resp->result = NIFM_UNKNOWN_CMD;
}

static void i_general_service(Service *s, IpcReq *req, IpcResp *resp) {
    (void)s;
    switch (req->cmd) {
    case 1: {  // GetClientId
        OUT(uint64_t, 0) = 1; resp_size(resp, 8); break;
    }
    case 4:  // CreateRequest -> IRequest
        ipc_return_object(resp, service_new("IRequest", i_request, NULL)); break;
    case 21: OUT(uint8_t, 0) = 0; resp_size(resp, 1); break;  // IsAnyInternetRequestAccepted
    default:
        nifm_unknown(s, req, resp);
    }
}

static void i_request(Service *s, IpcReq *req, IpcResp *resp) {
    (void)s;
    switch (req->cmd) {
    case 0: {  // GetRequestState: 1 = not submitted or error
        OUT(uint32_t, 0) = 1; resp_size(resp, 4); break;
    }
    case 1: {  // GetResult: error "no network"
        LOG("[nifm] IRequest cmd 1: GetResult: no network\n");
        resp->result = MAKE_RESULT(2, 1001);
        break;
    }
    case 2: {  // GetSystemEventReadableHandles: 2 events
        resp->copy_handles[resp->ncopy++] = new_event_handle();
        resp->copy_handles[resp->ncopy++] = new_event_handle();
        break;
    }
    case 3: break;  // Cancel
    case 4: break;  // Submit: never connects
    default:
        nifm_unknown(s, req, resp);
    }
}

SERVICE("nifm:u", nifm) {
    (void)s;
    switch (req->cmd) {
    case 4:  // CreateGeneralServiceOld
        ipc_return_object(resp, service_new("IGeneralService", i_general_service, NULL)); break;
    case 5:  // CreateGeneralService (PID + u64 in, ignored offline)
        ipc_return_object(resp, service_new("IGeneralService", i_general_service, NULL)); break;
    default:
        nifm_unknown(s, req, resp);
    }
}
