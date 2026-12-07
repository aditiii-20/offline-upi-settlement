package com.offlineupi.settlement.api;

import com.offlineupi.common.model.SignedVoucher;
import com.offlineupi.settlement.api.ApiModels.DeviceView;
import com.offlineupi.settlement.api.ApiModels.FreezeRequest;
import com.offlineupi.settlement.api.ApiModels.LoadVoucherRequest;
import com.offlineupi.settlement.api.ApiModels.RegisterDeviceRequest;
import com.offlineupi.settlement.device.DeviceService;
import com.offlineupi.settlement.voucher.VoucherService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class DeviceController {

    private final DeviceService devices;
    private final VoucherService vouchers;

    DeviceController(DeviceService devices, VoucherService vouchers) {
        this.devices = devices;
        this.vouchers = vouchers;
    }

    @PostMapping("/api/v1/ops/devices")
    @ResponseStatus(HttpStatus.CREATED)
    DeviceView register(@Valid @RequestBody RegisterDeviceRequest request) {
        return DeviceView.of(devices.register(request.vpa(), request.publicKey()));
    }

    @GetMapping("/api/v1/ops/devices/{deviceId}")
    DeviceView get(@PathVariable String deviceId) {
        return DeviceView.of(devices.get(deviceId));
    }

    @PostMapping("/api/v1/ops/devices/{deviceId}/freeze")
    DeviceView freeze(@PathVariable String deviceId, @Valid @RequestBody FreezeRequest request) {
        return DeviceView.of(devices.freeze(deviceId, request.reason()));
    }

    @PostMapping("/api/v1/ops/devices/{deviceId}/unfreeze")
    DeviceView unfreeze(@PathVariable String deviceId) {
        return DeviceView.of(devices.unfreeze(deviceId));
    }

    /** Called by the phone itself while online; authenticated by the device signature in the body. */
    @PostMapping("/api/v1/devices/{deviceId}/vouchers")
    @ResponseStatus(HttpStatus.CREATED)
    SignedVoucher loadVoucher(@PathVariable String deviceId, @Valid @RequestBody LoadVoucherRequest request) {
        return vouchers.issue(deviceId, request.amountPaise(), request.requestTimestampMs(), request.signature());
    }
}
