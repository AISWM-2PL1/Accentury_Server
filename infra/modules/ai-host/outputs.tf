output "asg_name" {
  value       = aws_autoscaling_group.ai.name
  description = "ai 호스트 ASG 이름 (KAN-36). 교체 실증(강제 종료)과 인스턴스 조회에 쓴다."
}

output "log_group_name" {
  value       = aws_cloudwatch_log_group.ai.name
  description = "ai 컨테이너 로그 그룹 (KAN-203). awslogs 드라이버가 ai/<인스턴스 ID> 스트림을 만든다."
}

output "iam_role_name" {
  value       = aws_iam_role.this.name
  description = "이 호스트의 EC2 역할 이름"
}

output "launch_hook_name" {
  value       = aws_autoscaling_lifecycle_hook.launch_ready.name
  description = "새 인스턴스가 준비를 알리는 시작 수명 주기 훅 (KAN-381). 대기 중인 인스턴스: aws autoscaling describe-auto-scaling-instances (LifecycleState Pending:Wait)."
}
