param(
    [string]$Channels = "WECHAT_PAY,ALIPAY,HUIFU",
    [string]$TradeDate = ""
)

$arguments = @(
    "test",
    "-Dpayinfo.gateway.live.enabled=true",
    "-Dpayinfo.gateway.live.channels=$Channels"
)

if ($TradeDate -ne "") {
    $arguments += "-Dpayinfo.gateway.live.trade-date=$TradeDate"
}

mvn -q @arguments

exit $LASTEXITCODE
