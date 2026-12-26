// friend:u: offline implementation of the friend's notification service.
// friend:u (IServiceCreator): cmd 1 CreateNotificationService -> INotificationService.
// INotificationService: cmd 0 GetEvent (an event that is never signaled),
// cmd 2 Pop (error: no notification). Unhandled commands answer "ok"
// (the game requires this - see run logs).
#include <stdint.h>

#include "../hle.h"
#include "../ipc.h"

static uint32_t new_event_handle(void) {
    uint32_t w, r;
    kernel_create_event_pair(&w, &r);
    return r;
}

static void i_notification_service(Service *s, IpcReq *req, IpcResp *resp) {
    (void)s;
    switch (req->cmd) {
    case 0: {  // GetEvent: an event that is never signaled
        resp->copy_handles[resp->ncopy++] = new_event_handle();
        break;
    }
    case 2: {  // Pop: no notification
        LOG("[friend] INotificationService cmd 2: Pop: no notification\n");
        resp->result = MAKE_RESULT(121, 15);  // Friends :: NotificationQueueEmpty
        break;
    }
    default: {
        LOG("[friend] unhandled INotificationService cmd %u (service answers ok)\n", req->cmd);
        resp_size(resp, 0x10);
    }
    }
}

SERVICE("friend:u", friend) {
    (void)s;
    switch (req->cmd) {
    case 1:  // CreateNotificationService
        ipc_return_object(resp, service_new("INotificationService", i_notification_service, NULL));
        break;
    default: {
        LOG("[friend] unhandled friend:u cmd %u (service answers ok)\n", req->cmd);
        resp_size(resp, 0x10);
    }
    }
}
